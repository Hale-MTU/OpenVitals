package tech.mmarca.openvitals.data.mirror.sync

import android.util.Log
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.mmarca.openvitals.data.mirror.aggregate.MirrorAggregates
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.MirrorChangeTokenEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorMetaEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordDao
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordKey
import tech.mmarca.openvitals.data.mirror.db.MirrorTypeStateEntity
import tech.mmarca.openvitals.data.mirror.db.SyncState
import tech.mmarca.openvitals.data.mirror.db.copyRow
import tech.mmarca.openvitals.data.mirror.db.inTransaction
import tech.mmarca.openvitals.data.mirror.db.toMirrorRow
import tech.mmarca.openvitals.data.mirror.db.toRecord
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import java.time.Instant

/** What one pull did. */
internal sealed interface MirrorPullResult {
    /** Nothing was read. */
    data class Skipped(val reason: Reason) : MirrorPullResult {
        enum class Reason { Paused, OtherAppsHidden, RateLimited }
    }

    /**
     * The change log was read to its end and [windowsRead] backfill steps were taken. [routesRead]
     * workouts got the route Health Connect had held back. [recordsFound] records the change log
     * never named were added, and [checkGoesOn] says there may be more of them to look for at once.
     * [medicalFailure] is why the medical records were not brought level this time, or null when
     * they were.
     */
    data class Pulled(
        val changesApplied: Int,
        val windowsRead: Int,
        val backfillComplete: Boolean,
        val routesRead: Int = 0,
        val recordsFound: Int = 0,
        val checkGoesOn: Boolean = false,
        val medicalFailure: Throwable? = null,
    ) : MirrorPullResult

    /** The pull stopped part way. What it had saved stays saved; the next pull goes on from there. */
    data class Stopped(val rateLimited: Boolean, val cause: Throwable) : MirrorPullResult
}

/**
 * Brings the local copy level with Health Connect. The only code that reads Health Connect to
 * fill the copy.
 *
 * A pull, in order:
 * 1. Forgets what may no longer be read: other apps' records of a type whose grant was taken
 *    back. This app's own records stay.
 * 2. Reads each group's change log to its end and applies it: a record written or changed is
 *    stored, a record deleted is removed. A group without a token is given one first, so a
 *    change made while its types are being copied is not lost.
 * 3. Reads again the workouts whose route Health Connect held back ([readWithheldRoutes]).
 * 4. Copies history, newest first, a step per type in turn, so every type has its recent days
 *    before any type goes deep. A step is saved whole when it ends: its records are stored, the
 *    records of its span Health Connect no longer has are removed, and the type's reach moves
 *    back. [windowBudget] steps at most, then the next pull goes on.
 * 5. Once every type is whole, looks for records Health Connect holds and its change log never
 *    named ([MirrorCopyCheck]).
 *
 * It reads through the reader support's strict path: one permit, the pacer, the tally, and the
 * one backoff. When Health Connect refuses, the pull stops and keeps what it saved.
 */
internal class MirrorPullEngine(
    private val database: HealthMirrorDatabase,
    private val support: HealthConnectReaderSupport,
    private val access: MirrorAccess,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val windowBudget: Int = DefaultWindowBudget,
    /** Told of every record that changes, so a total kept from Health Connect is asked again. */
    private val aggregates: MirrorAggregates? = null,
    /** The medical records, which have no change log and are pulled their own way. */
    private val medical: MirrorMedicalPull? = null,
) {
    private val records = database.recordDao()
    private val state = database.stateDao()
    private val mutex = Mutex()
    private val source = MirrorSourceReader(support)
    private val check = MirrorCopyCheck(state, source, nowMillis, fullBudget = windowBudget)

    suspend fun pull(): MirrorPullResult = mutex.withLock {
        if (!access.enabled()) return MirrorPullResult.Skipped(MirrorPullResult.Skipped.Reason.Paused)
        if (!access.readsOtherAppsDataNow()) {
            return MirrorPullResult.Skipped(MirrorPullResult.Skipped.Reason.OtherAppsHidden)
        }
        if (backoffActive()) return MirrorPullResult.Skipped(MirrorPullResult.Skipped.Reason.RateLimited)
        val startedMillis = nowMillis()
        try {
            val readable = access.readableTypes()
            forgetUnreadable(readable)
            applyHistoryGrant(access.historyReadGranted())
            var applied = 0
            for (group in MirrorTypeGroup.entries) applied += syncGroup(group, group.types intersect readable)
            val routes = readWithheldRoutes(readable)
            val windows = backfill(readable)
            // The medical records are their own pull: one that fails leaves the records' pull standing.
            val medicalFailure = try {
                medical?.pull()
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (HealthConnectRateLimitBackoff.isRateLimitFailure(failure)) throw failure
                failure
            }
            aggregates?.pulled()
            val wasComplete = historyComplete()
            val complete = isComplete(readable)
            state.putMeta(MirrorMetaEntity(MetaComplete, if (complete) "1" else "0"))
            state.putMeta(MirrorMetaEntity(MetaLastPull, nowMillis().toString()))
            // Last: a check Health Connect refuses leaves a copy that is level with the log.
            val checked = when {
                !complete -> MirrorCheckResult()
                !wasComplete -> MirrorCheckResult().also { check.copied(readable) }
                else -> check.run(readable) { type, read -> storeMissing(type, read, startedMillis) }
            }
            MirrorPullResult.Pulled(
                changesApplied = applied,
                windowsRead = windows,
                backfillComplete = complete,
                routesRead = routes,
                recordsFound = checked.found,
                checkGoesOn = checked.goesOn,
                medicalFailure = medicalFailure,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            MirrorPullResult.Stopped(HealthConnectRateLimitBackoff.isRateLimitFailure(failure), failure)
        }
    }

    /** When the last pull ended, in epoch millis, or null before the first. */
    suspend fun lastPullMillis(): Long? = state.meta(MetaLastPull)?.toLongOrNull()

    /** True when the last pull had copied the whole history of every type it may read. */
    suspend fun historyComplete(): Boolean = state.meta(MetaComplete) == "1"

    /**
     * Forgets the copy: records, totals, medical records, tokens. The next pull starts over.
     * What the app wrote that Health Connect has not taken yet stays, to be given to it.
     */
    suspend fun reset(beforeClear: suspend () -> Unit = {}) = mutex.withLock {
        database.inTransaction {
            beforeClear()
            records.clearSynced()
            state.clearTypeStates()
            state.clearChangeTokens()
            state.clearMeta()
            database.medicalDao().clearResources()
            database.medicalDao().clearSources()
        }
        aggregates?.clear()
    }

    private fun backoffActive(): Boolean = HealthConnectRateLimitBackoff.remainingMillis(nowMillis()) > 0L

    private suspend fun isComplete(readable: Set<MirrorRecordType>): Boolean {
        val complete = state.typeStates().filter { it.complete }.map { it.type }.toSet()
        return readable.all { it.code in complete }
    }

    private suspend fun forgetUnreadable(readable: Set<MirrorRecordType>) {
        val readableCodes = readable.map { it.code }.toSet()
        for (typeState in state.typeStates()) {
            if (typeState.type in readableCodes) continue
            database.inTransaction {
                records.deleteOthersOfType(typeState.type, access.ownPackage)
                state.deleteTypeState(typeState.type)
            }
            MirrorRecordType.ofCode(typeState.type)?.let { aggregates?.typeForgotten(it) }
        }
    }

    /** A history grant given since the last pull: the types copied to the old limit go further back. */
    private suspend fun applyHistoryGrant(granted: Boolean) {
        val before = state.meta(MetaHistoryRead) == "1"
        if (granted && !before) {
            for (typeState in state.typeStates().filter { it.complete }) {
                state.putTypeState(MirrorTypeStateEntity(typeState.type, typeState.coveredFromMillis, complete = false))
            }
        }
        state.putMeta(MirrorMetaEntity(MetaHistoryRead, if (granted) "1" else "0"))
    }

    /**
     * Keeps [group]'s token covering exactly [wanted] and reads its change log. A new token is
     * asked for before the old one is read to its end, so the two overlap and nothing falls
     * between them; a change applied twice is the same change.
     */
    private suspend fun syncGroup(group: MirrorTypeGroup, wanted: Set<MirrorRecordType>): Int {
        val wantedCodes = wanted.map { it.code }.sorted().joinToString(",")
        val current = state.changeTokens().firstOrNull { it.groupKey == group.key }
        if (current != null && current.typeCodes == wantedCodes) {
            return when (val drained = drain(group, current.token)) {
                null -> restart(group, wanted, wantedCodes)
                else -> drained
            }
        }
        if (wanted.isEmpty()) {
            if (current != null) state.deleteChangeToken(group.key)
            return 0
        }
        val next = newToken(group, wanted)
        var applied = 0
        if (current != null) {
            val drained = runCatching { drain(group, current.token) }.getOrElse { failure ->
                if (failure is CancellationException || HealthConnectRateLimitBackoff.isRateLimitFailure(failure)) {
                    throw failure
                }
                null
            }
            // An old log that cannot be read to its end may have lost a change: copy those types again.
            if (drained == null) resetCoverage(wanted) else applied = drained
        }
        state.putChangeToken(MirrorChangeTokenEntity(group.key, next, wantedCodes, nowMillis()))
        startCoverage(wanted)
        return applied
    }

    /** A token Health Connect no longer knows: a new one, and the group's types copied again. */
    private suspend fun restart(group: MirrorTypeGroup, wanted: Set<MirrorRecordType>, wantedCodes: String): Int {
        val next = newToken(group, wanted)
        state.putChangeToken(MirrorChangeTokenEntity(group.key, next, wantedCodes, nowMillis()))
        resetCoverage(wanted)
        return 0
    }

    private suspend fun newToken(group: MirrorTypeGroup, types: Set<MirrorRecordType>): String =
        support.withHealthConnectOrThrow("mirrorChangesToken[${group.key}]") {
            support.source().getChangesToken(ChangesTokenRequest(types.map { it.recordClass }.toSet()))
        }

    /** Applies [token]'s log to its end. Null when the token has expired. */
    private suspend fun drain(group: MirrorTypeGroup, token: String): Int? {
        var current = token
        var applied = 0
        while (true) {
            val response = support.withHealthConnectOrThrow("mirrorChanges[${group.key}]") {
                support.source().getChanges(current)
            }
            if (response.changesTokenExpired) return null
            val upserted = response.changes.filterIsInstance<UpsertionChange>()
                .map { it.record }
                .filter { MirrorRecordType.of(it::class) != null }
                .map { it.toMirrorRow() }
            // A page lists its upserts and its deletions apart, with no order between them, and an upsert
            // only while Health Connect still holds the record. So an id in both was deleted and written
            // again, as an app does that replaces a night under its client id: the record stays.
            val present = upserted.mapNotNull { it.hcId }.toHashSet()
            val deleted = response.changes.filterIsInstance<DeletionChange>().map { it.recordId }.filterNot { it in present }
            val next = response.nextChangesToken
            database.inTransaction {
                if (upserted.isNotEmpty()) {
                    val merged = incoming(upserted)
                    // The span a record had before the change counts too: it may have moved.
                    changedKeys(records.keysByHcIdsChunked(merged.mapNotNull { it.hcId }))
                    records.upsert(merged)
                    changed(merged)
                    noteWithheldRoutes(response.changes.filterIsInstance<UpsertionChange>().map { it.record })
                }
                if (deleted.isNotEmpty()) {
                    changedKeys(records.keysByHcIdsChunked(deleted))
                    deleted.chunked(MirrorRecordDao.MaxBoundIds).forEach { records.deleteByHcIds(it) }
                }
                state.putChangeToken(
                    state.changeTokens().first { it.groupKey == group.key }.let {
                        MirrorChangeTokenEntity(it.groupKey, next, it.typeCodes, it.issuedMillis)
                    },
                )
            }
            applied += upserted.size + deleted.size
            current = next
            if (!response.hasMore) return applied
        }
    }

    /**
     * Remembers how far back a workout with its route held back reaches. Health Connect shows another
     * app's route only to an app on screen that holds the route grant, so a pull in the background,
     * or before the grant, stores the workout without it, and the change log does not name it again.
     */
    private suspend fun noteWithheldRoutes(read: List<Record>) {
        val earliest = read.filter { it.isRouteWithheld() }.minOfOrNull { HealthRecordInternals.startTime(it).toEpochMilli() } ?: return
        // No note yet: the whole copy is still to be looked through.
        val noted = state.meta(MetaRoutesWithheldFrom) ?: return
        val from = minOf(noted.toLongOrNull() ?: Long.MAX_VALUE, earliest)
        state.putMeta(MirrorMetaEntity(MetaRoutesWithheldFrom, from.toString()))
    }

    /**
     * Reads again the workouts stored without a route Health Connect held back, now that it would
     * give it: newest first, a window of sessions a call, at most [RouteWindowBudget] calls a pull.
     * Returns how many got their route. A failure other than a refusal leaves them for the next pull.
     */
    private suspend fun readWithheldRoutes(readable: Set<MirrorRecordType>): Int {
        if (MirrorRecordType.ExerciseSession !in readable) return 0
        val noted = state.meta(MetaRoutesWithheldFrom)
        if (noted == NoRoutesWithheld || !access.readsOtherAppsRoutesNow()) return 0
        return try {
            rereadRoutes(withheldSessions(noted?.toLongOrNull() ?: Long.MIN_VALUE))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            if (HealthConnectRateLimitBackoff.isRateLimitFailure(failure)) throw failure
            Log.w(TAG, "Held back routes not read", failure)
            0
        }
    }

    private suspend fun rereadRoutes(withheld: Map<String, Long>): Int {
        val type = MirrorRecordType.ExerciseSession
        var left = withheld.values.toList()
        var earliestLeft = Long.MAX_VALUE
        var found = 0
        var windows = 0
        while (left.isNotEmpty() && windows < RouteWindowBudget && !backoffActive()) {
            val newest = left.first()
            val from = newest - type.backfillWindowDays * DayMillis
            val read = source.read(type, TimeRangeFilter.between(Instant.ofEpochMilli(from), Instant.ofEpochMilli(newest + 1)))
                .filter { it.metadata.id in withheld }
            val (still, given) = read.partition { it.isRouteWithheld() }
            if (given.isNotEmpty()) database.inTransaction { records.upsert(incoming(given.map { it.toMirrorRow() })) }
            found += given.size
            // Still held back: the app left the screen meanwhile. One not returned is out of reach, and not asked again.
            still.forEach { earliestLeft = minOf(earliestLeft, HealthRecordInternals.startTime(it).toEpochMilli()) }
            left = left.dropWhile { it >= from }
            windows++
        }
        left.lastOrNull()?.let { earliestLeft = minOf(earliestLeft, it) }
        val note = if (earliestLeft == Long.MAX_VALUE) NoRoutesWithheld else earliestLeft.toString()
        state.putMeta(MirrorMetaEntity(MetaRoutesWithheldFrom, note))
        return found
    }

    /** Other apps' workouts from [fromMillis] on that the copy holds with their route held back: id to start, newest first. */
    private suspend fun withheldSessions(fromMillis: Long): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        var beforeMillis = Long.MAX_VALUE
        var beforeRowId = Long.MAX_VALUE
        while (true) {
            val page = records.pageDescending(
                MirrorRecordType.ExerciseSession.code, fromMillis, Long.MAX_VALUE, beforeMillis, beforeRowId, RouteScanPage,
            )
            for (row in page) {
                val id = row.hcId ?: continue
                if (row.originPackage != access.ownPackage && row.toRecord().isRouteWithheld()) out[id] = row.startMillis
            }
            if (page.size < RouteScanPage) return out
            beforeMillis = page.last().startMillis
            beforeRowId = page.last().rowId
        }
    }

    private fun Record.isRouteWithheld(): Boolean =
        this is ExerciseSessionRecord && exerciseRouteResult is ExerciseRouteResult.ConsentRequired

    /** Types not copied yet start from nothing. Types already copied keep their reach. */
    private suspend fun startCoverage(types: Set<MirrorRecordType>) {
        for (type in types) {
            if (state.typeState(type.code) == null) {
                state.putTypeState(MirrorTypeStateEntity(type.code, coveredFromMillis = null, complete = false))
            }
        }
    }

    /** The rows stay; the reach is forgotten, so reads go to Health Connect until the copy is redone. */
    private suspend fun resetCoverage(types: Set<MirrorRecordType>) {
        for (type in types) {
            state.putTypeState(MirrorTypeStateEntity(type.code, coveredFromMillis = null, complete = false))
        }
    }

    /** One step per unfinished type in turn, until all are done or the budget is spent. */
    private suspend fun backfill(readable: Set<MirrorRecordType>): Int {
        var windows = 0
        while (windows < windowBudget) {
            val pending = state.typeStates()
                .filter { !it.complete }
                .mapNotNull { MirrorRecordType.ofCode(it.type) }
                .filter { it in readable }
                .sortedBy { it.code }
            if (pending.isEmpty()) return windows
            for (type in pending) {
                if (windows >= windowBudget || backoffActive()) return windows
                step(type)
                windows++
            }
        }
        return windows
    }

    /**
     * One step back in [type]'s history. The first step reads from a window before now to
     * whenever, since a plan can be in the future. Each later step asks for the newest record
     * before the reach and reads the window that ends with it, so months with no records cost one
     * call, not one per window. No record before the reach: the type is whole.
     */
    private suspend fun step(type: MirrorRecordType) {
        val typeState = state.typeState(type.code) ?: return
        val windowMillis = type.backfillWindowDays * DayMillis
        val coveredFrom = typeState.coveredFromMillis
        if (coveredFrom == null) {
            val from = nowMillis() - windowMillis
            saveWindow(type, from, Long.MAX_VALUE, source.read(type, TimeRangeFilter.after(Instant.ofEpochMilli(from))))
            return
        }
        val newest = source.newestBefore(type, coveredFrom)
        if (newest == null) {
            database.inTransaction {
                removeGone(type, Long.MIN_VALUE, coveredFrom, seen = emptySet())
                state.putTypeState(MirrorTypeStateEntity(type.code, coveredFrom, complete = true))
            }
            return
        }
        // The window ends at the reach, so the empty span between the newest record and it is covered too.
        val from = minOf(newest, coveredFrom - windowMillis)
        val window = TimeRangeFilter.between(Instant.ofEpochMilli(from), Instant.ofEpochMilli(coveredFrom))
        saveWindow(type, from, coveredFrom, source.read(type, window))
    }

    /**
     * Stores a step whole: its records, the removal of rows in its span Health Connect did not
     * return, and the type's new reach. A row not yet in Health Connect (no Health Connect id)
     * is never removed here.
     */
    private suspend fun saveWindow(
        type: MirrorRecordType,
        fromMillis: Long,
        toMillis: Long,
        read: List<Record>,
    ) {
        val rows = read.map { it.toMirrorRow() }
        val seen = rows.mapNotNull { it.hcId }.toHashSet()
        database.inTransaction {
            incoming(rows).chunked(UpsertChunk).forEach { records.upsert(it) }
            noteWithheldRoutes(read)
            removeGone(type, fromMillis, toMillis, seen)
            aggregates?.recordsCopied(type, fromMillis, maxOf(toMillis, rows.maxOfOrNull { it.endMillis } ?: toMillis))
            state.putTypeState(MirrorTypeStateEntity(type.code, fromMillis, complete = false))
        }
    }

    /**
     * Stores those of [read] the copy lacks and returns how many. A record last written since the
     * pull began ([sinceMillis]) is not missing: the next reading of the change log brings it.
     */
    private suspend fun storeMissing(type: MirrorRecordType, read: List<Record>, sinceMillis: Long): Int {
        val older = read.filter { it.metadata.lastModifiedTime.toEpochMilli() < sinceMillis }
        return database.inTransaction {
            val held = records.keysByHcIdsChunked(older.map { it.metadata.id }).mapNotNull { it.hcId }.toHashSet()
            val lacking = older.filterNot { it.metadata.id in held }
            val rows = incoming(lacking.map { it.toMirrorRow() })
            if (rows.isNotEmpty()) {
                rows.chunked(UpsertChunk).forEach { records.upsert(it) }
                noteWithheldRoutes(lacking)
                aggregates?.recordsChanged(type, rows.minOf { it.startMillis }, rows.maxOf { it.endMillis })
            }
            rows.size
        }
    }

    private suspend fun removeGone(type: MirrorRecordType, fromMillis: Long, toMillis: Long, seen: Set<String>) {
        val gone = records.hcIdsBetween(type.code, fromMillis, toMillis).filterNot { it in seen }
        if (gone.isEmpty()) return
        changedKeys(records.keysByHcIdsChunked(gone))
        gone.chunked(MirrorRecordDao.MaxBoundIds).forEach { records.deleteByHcIds(it) }
    }

    /**
     * Records from Health Connect, made ready to store over what the app wrote:
     * - one the app deleted and Health Connect has not yet been told of stays out;
     * - one the app changed and has not yet given Health Connect keeps the app's version;
     * - one the copy holds keeps the id the app knows it by;
     * - one the app wrote and Health Connect took, before its id was saved here, is matched by
     *   the client id and takes that row's place, keeping its id as an alias.
     */
    private suspend fun incoming(rows: List<MirrorRecordEntity>): List<MirrorRecordEntity> {
        if (rows.isEmpty()) return rows
        val outbox = database.outboxDao()
        val hcIds = rows.mapNotNull { it.hcId }
        val deletedHere = hcIds.chunked(MirrorRecordDao.MaxBoundIds).flatMap { outbox.tombstonedHcIds(it) }.toHashSet()
        val held = records.keysByHcIdsChunked(hcIds).associateBy { it.hcId }
        val out = ArrayList<MirrorRecordEntity>(rows.size)
        for (row in rows) {
            if (row.hcId in deletedHere) continue
            val mine = held[row.hcId]
            if (mine != null) {
                if (mine.syncState == SyncState.Pending) continue
                out += row.copyRow(mirrorId = mine.mirrorId, localId = mine.localId)
                continue
            }
            val clientId = row.clientRecordId
            if (clientId != null && row.originPackage == access.ownPackage) {
                if (outbox.tombstonedClientIds(row.type, listOf(clientId)).isNotEmpty()) continue
                val unsaved = records.keysByClientRecordIds(row.type, listOf(clientId))
                    .firstOrNull { it.originPackage == access.ownPackage && it.hcId == null }
                if (unsaved != null) {
                    records.deleteByMirrorIds(listOf(unsaved.mirrorId))
                    out += row.copyRow(localId = unsaved.mirrorId)
                    continue
                }
            }
            out += row
        }
        return out
    }

    private suspend fun changed(rows: List<MirrorRecordEntity>) {
        val sink = aggregates ?: return
        for (row in rows) {
            val type = MirrorRecordType.ofCode(row.type) ?: continue
            sink.recordsChanged(type, row.startMillis, row.endMillis)
        }
    }

    /** [changed] for rows read without their records: the span a record had before it changed. */
    private suspend fun changedKeys(keys: List<MirrorRecordKey>) {
        val sink = aggregates ?: return
        for (key in keys) {
            val type = MirrorRecordType.ofCode(key.type) ?: continue
            sink.recordsChanged(type, key.startMillis, key.endMillis)
        }
    }

    private suspend fun MirrorRecordDao.keysByHcIdsChunked(ids: List<String>): List<MirrorRecordKey> =
        ids.chunked(MirrorRecordDao.MaxBoundIds).flatMap { keysByHcIds(it) }

    companion object {
        const val DefaultWindowBudget = 60
        private const val TAG = "MirrorPullEngine"

        /** Calls a pull may spend on held back routes; the rest wait for the next. */
        private const val RouteWindowBudget = 24

        /** Workouts looked through at a time: one with its route is large. */
        private const val RouteScanPage = 50
        private const val UpsertChunk = 500
        private const val DayMillis = 24L * 60 * 60 * 1000
        private const val MetaLastPull = "last_pull_millis"
        private const val MetaHistoryRead = "history_read"
        private const val MetaComplete = "history_complete"

        /** The start of the earliest workout with its route held back, or [NoRoutesWithheld]. Absent: not looked yet. */
        private const val MetaRoutesWithheldFrom = "routes_withheld_from"
        private const val NoRoutesWithheld = "none"
    }
}
