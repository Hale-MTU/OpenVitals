package tech.mmarca.openvitals.data.mirror.sync

import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.data.mirror.aggregate.MirrorAggregates
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorTombstoneEntity
import tech.mmarca.openvitals.data.mirror.db.PushError
import tech.mmarca.openvitals.data.mirror.db.copyRow
import tech.mmarca.openvitals.data.mirror.db.inTransaction
import tech.mmarca.openvitals.data.mirror.db.toRecord
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import tech.mmarca.openvitals.healthconnect.OversizedRouteShrinker
import kotlin.reflect.KClass

/** What one push did. */
internal data class MirrorPushResult(
    val pushed: Int,
    val deleted: Int,
    /** True when it stopped for Health Connect: paused, refusing, or the backoff running. */
    val stopped: Boolean,
)

/**
 * Gives Health Connect what the app wrote to the copy: the pending rows, then the deletions.
 *
 * A new record is inserted with the client id the copy gave it, so offering it twice writes it
 * once. A changed record that has a client id is inserted again under it, which Health Connect
 * takes as an update; one without is updated by its Health Connect id. A deletion is made by
 * Health Connect id or client id.
 *
 * Writes go through the reader support's write guard: the one backoff, the tally. A refusal for a
 * rate limit stops the push and leaves the rest pending. A missing write grant marks the rows
 * [PushError.Permission], and a record Health Connect will not take [PushError.Refused]; those are
 * offered again only when asked, since offering them every time would spend calls for nothing.
 */
internal class MirrorOutbox(
    private val database: HealthMirrorDatabase,
    private val support: HealthConnectReaderSupport,
    private val aggregates: MirrorAggregates? = null,
    private val routeGaps: (String) -> List<RouteGap> = { emptyList() },
) {
    private val outbox = database.outboxDao()
    private val records = database.recordDao()
    private val mutex = Mutex()

    private class Stop : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    suspend fun push(retryErrors: Boolean = false): MirrorPushResult = mutex.withLock {
        var pushed = 0
        var deleted = 0
        try {
            for (rows in outbox.pendingRows(retryErrors, MaxRowsPerPush).groupBy { it.type }.values) {
                for (batch in rows.chunked(BatchSize)) pushed += pushBatch(batch)
            }
            for (tombstones in outbox.tombstones(retryErrors, MaxRowsPerPush).groupBy { it.type }.values) {
                for (batch in tombstones.chunked(BatchSize)) deleted += deleteBatch(batch)
            }
            MirrorPushResult(pushed, deleted, stopped = false)
        } catch (stop: Stop) {
            MirrorPushResult(pushed, deleted, stopped = true)
        }
    }

    /** Pending rows of one type. The number Health Connect took. */
    private suspend fun pushBatch(rows: List<MirrorRecordEntity>): Int {
        val type = MirrorRecordType.ofCode(rows.first().type) ?: return 0
        val ready = rows.mapNotNull { row -> forHealthConnect(row)?.let { row to it } }
        val inserts = ready.filter { (row, _) -> row.hcId == null || row.clientRecordId != null }
        val updates = ready.filter { (row, _) -> row.hcId != null && row.clientRecordId == null }
        var taken = 0
        if (inserts.isNotEmpty()) taken += write(type, inserts, insert = true)
        if (updates.isNotEmpty()) taken += write(type, updates, insert = false)
        return taken
    }

    /**
     * Writes [pairs] in one call; when that is refused, each half on its own, down to one record.
     * A refusal names no record and may be the batch's size: Health Connect caps a call's records
     * in bytes ("Records chunk size exceeded the max chunk limit"), and an import's batch of
     * workouts or heart rate can pass it. Halves find the bad record, or a size that fits, in a few
     * calls; one record at a time spent a call on each of up to [BatchSize].
     */
    private suspend fun write(
        type: MirrorRecordType,
        pairs: List<Pair<MirrorRecordEntity, Record>>,
        insert: Boolean,
    ): Int {
        val outcome = attempt(type, pairs.map { it.second }, insert)
        if (outcome is Outcome.Written) {
            done(pairs.map { it.first }, outcome.ids)
            return pairs.size
        }
        if (outcome is Outcome.Permission) {
            outbox.markRowError(pairs.map { it.first.mirrorId }, PushError.Permission)
            return 0
        }
        if (pairs.size == 1) {
            outbox.markRowError(listOf(pairs.single().first.mirrorId), PushError.Refused)
            return 0
        }
        val half = (pairs.size + 1) / 2
        return write(type, pairs.subList(0, half), insert) + write(type, pairs.subList(half, pairs.size), insert)
    }

    private sealed interface Outcome {
        class Written(val ids: List<String>?) : Outcome
        data object Permission : Outcome
        data object Refused : Outcome
    }

    /** One call to Health Connect, with a route too big for one record thinned and offered again. */
    private suspend fun attempt(type: MirrorRecordType, batch: List<Record>, insert: Boolean): Outcome {
        var current = batch
        repeat(MaxRouteShrinks + 1) {
            try {
                val ids = support.withWriteGuard(if (insert) "mirrorPushInsert[${type.name}]" else "mirrorPushUpdate[${type.name}]") {
                    if (insert) {
                        support.source().insertRecords(current).recordIdsList
                    } else {
                        support.source().updateRecords(current)
                        emptyList()
                    }
                } ?: throw Stop()
                return Outcome.Written(if (insert) ids else null)
            } catch (failure: Throwable) {
                if (failure is CancellationException || failure is Stop) throw failure
                if (HealthConnectRateLimitBackoff.isRateLimitFailure(failure)) throw Stop()
                if (failure is SecurityException) return Outcome.Permission
                val (limit, was) = OversizedRouteShrinker.recordSizeOverrun(failure) ?: return Outcome.Refused
                val gaps = try {
                    current.filterIsInstance<ExerciseSessionRecord>().mapNotNull { it.metadata.clientRecordId }
                        .associateWith(routeGaps)
                } catch (_: IllegalStateException) {
                    return Outcome.Refused
                } catch (_: IllegalArgumentException) {
                    return Outcome.Refused
                } catch (_: ClassCastException) {
                    return Outcome.Refused
                }
                current = OversizedRouteShrinker.shrink(current, limit, was, gaps) ?: return Outcome.Refused
            }
        }
        return Outcome.Refused
    }

    /** Health Connect took [rows]: they are synced now, under the ids it gave. */
    private suspend fun done(rows: List<MirrorRecordEntity>, ids: List<String>?) {
        database.inTransaction {
            rows.forEachIndexed { index, row ->
                val hcId = ids?.getOrNull(index)?.takeIf { it.isNotEmpty() } ?: row.hcId ?: return@forEachIndexed
                // A record already in Health Connect that the copy held apart, now one with this row.
                records.byHcIds(listOf(hcId))
                    .filter { it.mirrorId != row.mirrorId }
                    .forEach { records.deleteByMirrorIds(listOf(it.mirrorId)) }
                outbox.markPushed(row.mirrorId, hcId)
            }
        }
        val type = MirrorRecordType.ofCode(rows.first().type) ?: return
        // A total asked while the rows waited left them out, or counted a changed one as it was before.
        rows.forEach { aggregates?.recordsChanged(type, it.startMillis, it.endMillis) }
        rows.filter { it.hcId != null }.minOfOrNull { it.lastModifiedMillis }
            ?.let { aggregates?.askedWhileWaiting(type, it) }
    }

    /**
     * The record Health Connect is given for [row]: no id for a new one, its Health Connect id for
     * a change. A workout tied to a plan written here names the plan by its Health Connect id;
     * until the plan has one, the workout waits.
     */
    private suspend fun forHealthConnect(row: MirrorRecordEntity): Record? {
        val record = row.copyRow(mirrorId = row.hcId ?: "").toRecord()
        if (record !is ExerciseSessionRecord) return record
        val planId = record.plannedExerciseSessionId ?: return record
        val plan = records.byAnyId(planId) ?: return record
        val planHcId = plan.hcId ?: return null
        if (planHcId == planId) return record
        return HealthRecordInternals.exerciseSession(
            record.startTime,
            record.startZoneOffset,
            record.endTime,
            record.endZoneOffset,
            record.metadata,
            record.exerciseType,
            record.title,
            record.notes,
            record.segments,
            record.laps,
            record.exerciseRouteResult,
            planHcId,
            record.rateOfPerceivedExertion,
        )
    }

    private suspend fun deleteBatch(tombstones: List<MirrorTombstoneEntity>): Int {
        val type = MirrorRecordType.ofCode(tombstones.first().type) ?: return 0
        val ids = tombstones.mapNotNull { it.hcId }
        val clientIds = tombstones.mapNotNull { it.clientRecordId }
        try {
            support.withWriteGuard("mirrorPushDelete[${type.name}]") {
                support.source().deleteRecords(type.recordClass.asRecordClass(), ids, clientIds)
            } ?: throw Stop()
        } catch (failure: Throwable) {
            if (failure is CancellationException || failure is Stop) throw failure
            if (HealthConnectRateLimitBackoff.isRateLimitFailure(failure)) throw Stop()
            val error = if (failure is SecurityException) PushError.Permission else PushError.Refused
            outbox.markTombstoneError(tombstones.map { it.rowId }, error)
            return 0
        }
        outbox.removeTombstones(tombstones.map { it.rowId })
        // A total asked while the deletions waited still counted the records.
        aggregates?.askedWhileWaiting(type, tombstones.minOf { it.createdMillis })
        return tombstones.size
    }

    companion object {
        private const val BatchSize = 200
        private const val MaxRowsPerPush = 2_000
        private const val MaxRouteShrinks = 3
    }
}

@Suppress("UNCHECKED_CAST")
private fun KClass<out Record>.asRecordClass(): KClass<Record> = this as KClass<Record>
