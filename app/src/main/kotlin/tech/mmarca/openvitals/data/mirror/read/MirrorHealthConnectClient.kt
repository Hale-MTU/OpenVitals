package tech.mmarca.openvitals.data.mirror.read

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ReadRecordResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.response.InsertRecordsResponse
import tech.mmarca.openvitals.data.mirror.aggregate.MirrorAggregates
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordCodec
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.MirrorTombstoneEntity
import tech.mmarca.openvitals.data.mirror.db.SyncState
import tech.mmarca.openvitals.data.mirror.db.copyRow
import tech.mmarca.openvitals.data.mirror.db.inTransaction
import tech.mmarca.openvitals.data.mirror.db.stampedBy
import tech.mmarca.openvitals.data.mirror.sync.MirrorOutbox
import java.util.UUID
import tech.mmarca.openvitals.data.mirror.db.toRow
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import tech.mmarca.openvitals.healthconnect.OverlappingRecordReads
import tech.mmarca.openvitals.healthconnect.partialCopyAllowed
import tech.mmarca.openvitals.healthconnect.requireHealthConnectAllowed
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordDao
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorStateDao
import tech.mmarca.openvitals.data.mirror.db.toRecord
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

/**
 * Health Connect as the readers see it, answered from the local copy where the copy holds the
 * answer, and by [source] (Health Connect itself) where it does not yet.
 *
 * A read is answered here when the copy of its type reaches back far enough: when every record
 * of the type that could be in the range is in the copy. Otherwise the whole read, every page of
 * it, goes to [source], so a result never mixes the two.
 *
 * The answer follows Health Connect's rules: a range holds the records that start in it, the
 * start included and the end left out; a range in local time is matched on the record's local
 * start; the origin filter keeps the listed apps; records come oldest first unless asked
 * otherwise, in pages of `pageSize`. A page token from here starts with [TokenPrefix]; any other
 * token is [source]'s.
 *
 * Everything else, writes and aggregates included, goes to [source].
 */
internal class MirrorHealthConnectClient(
    private val source: HealthConnectClient,
    private val records: MirrorRecordDao,
    private val states: MirrorStateDao,
    /** This app's package: a record it writes is stamped with it, as Health Connect does. */
    private val ownPackage: String = "",
    /** Told of every record a write here changes, so a kept total is asked again. */
    private val aggregates: MirrorAggregates? = null,
    /**
     * With these, a write is stored in the copy first and given to Health Connect by the outbox,
     * at once when it can be. Without, it goes straight to Health Connect and is copied after.
     */
    private val database: HealthMirrorDatabase? = null,
    private val outbox: MirrorOutbox? = null,
    /** Called after every write the copy takes: the dashboard's resume check counts writes. */
    private val onLocalWrite: () -> Unit = {},
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Told how long each page took in SQL and in decoding, for the performance log. */
    private val trace: ((String) -> Unit)? = null,
) : HealthConnectClient by source, OverlappingRecordReads {

    private val coverage = MirrorCoverage(states, database)

    override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> {
        val type = MirrorRecordType.of(request.recordType) ?: return fromSource { source.readRecords(request) }
        val token = request.pageToken
        if (token != null && !token.startsWith(TokenPrefix)) return fromSource { source.readRecords(request) }
        val range = QueryRange.of(request.timeRangeFilter)
        if (token == null && !isCovered(type, range.fromMillis)) return fromSource { source.readRecords(request) }
        return readPage(type, request, range, token?.let(PageCursor::parse))
    }

    /**
     * The records of [recordType] that start at or after [earliestStart] and overlap
     * `[start, end)`, oldest first, filtered on their end in SQL; null when the copy does not hold
     * that range, and the caller reads as it would from Health Connect.
     */
    override suspend fun <R : Record> readOverlapping(
        recordType: KClass<R>,
        earliestStart: Instant,
        start: Instant,
        end: Instant,
    ): List<R>? {
        val type = MirrorRecordType.of(recordType) ?: return null
        val earliest = earliestStart.toEpochMilli()
        if (!isCovered(type, earliest)) return null
        val out = ArrayList<R>()
        var position = PageCursor.start(ascending = true)
        var queryNanos = 0L
        var decodeNanos = 0L
        while (true) {
            val queried = System.nanoTime()
            val rows = records.overlappingAscending(
                type.code, earliest, start.toEpochMilli(), end.toEpochMilli(),
                position.startMillis, position.rowId, OverlapPageSize,
            )
            val decoding = System.nanoTime()
            queryNanos += decoding - queried
            for (row in rows) {
                @Suppress("UNCHECKED_CAST")
                out += row.toRecord() as R
            }
            decodeNanos += System.nanoTime() - decoding
            if (rows.size < OverlapPageSize) break
            val last = rows.last()
            position = PageCursor(last.startMillis, last.rowId)
        }
        trace?.invoke(
            "mirror.readOverlapping type=${type.name} records=${out.size} " +
                "queryMs=${queryNanos / 1_000_000} decodeMs=${decodeNanos / 1_000_000}",
        )
        return out
    }

    override suspend fun <T : Record> readRecord(recordType: KClass<T>, recordId: String): ReadRecordResponse<T> {
        val type = MirrorRecordType.of(recordType) ?: return fromSource { source.readRecord(recordType, recordId) }
        val row = records.byAnyId(recordId)
        if (row == null || row.type != type.code) return fromSource { source.readRecord(recordType, recordId) }
        @Suppress("UNCHECKED_CAST")
        return HealthRecordInternals.readRecordResponse(row.toRecord() as T)
    }

    override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
        val local = database
        if (local == null || outbox == null || records.any { MirrorRecordType.of(it::class) == null }) {
            val response = source.insertRecords(records)
            copy(records.zip(response.recordIdsList).mapNotNull { (record, id) -> ownRow(record, id) })
            return response
        }
        val ids = local.inTransaction { records.map { storeInsert(it) } }
        afterLocalWrite()
        // A record Health Connect took at once is known by its id from now on.
        return HealthRecordInternals.insertRecordsResponse(ids.map { id -> this.records.byAnyId(id)?.mirrorId ?: id })
    }

    override suspend fun updateRecords(records: List<Record>) {
        val local = database
        if (local == null || outbox == null || records.any { MirrorRecordType.of(it::class) == null }) {
            source.updateRecords(records)
            copy(records.mapNotNull { record -> ownRow(record, record.metadata.id) })
            return
        }
        local.inTransaction { records.forEach { storeUpdate(it) } }
        afterLocalWrite()
    }

    override suspend fun deleteRecords(
        recordType: KClass<out Record>,
        recordIdsList: List<String>,
        clientRecordIdsList: List<String>,
    ) {
        val type = MirrorRecordType.of(recordType)
        val local = database
        if (local == null || outbox == null || type == null) {
            source.deleteRecords(recordType, recordIdsList, clientRecordIdsList)
            if (type != null) forgetDeleted(type, recordIdsList, clientRecordIdsList)
            return
        }
        local.inTransaction { storeDelete(type, recordIdsList, clientRecordIdsList) }
        afterLocalWrite()
    }

    /**
     * A record written here, stored pending. One with the client id of a record this app wrote
     * before replaces it at the same or a higher version and is ignored at a lower one, as Health
     * Connect does (a re-import at version 0 corrects what it wrote before); either way it keeps
     * that record's id. A new one is given an id of its own, and a
     * client id when it has none, so offering it to Health Connect twice writes it once.
     */
    private suspend fun storeInsert(record: Record): String {
        val type = checkNotNull(MirrorRecordType.of(record::class))
        val clientId = record.metadata.clientRecordId
        val existing = clientId?.let { id ->
            records.keysByClientRecordIds(type.code, listOf(id)).firstOrNull { it.originPackage == ownPackage }
        }
        val encoded = MirrorRecordCodec.encode(record)
        if (existing != null) {
            if (record.metadata.clientRecordVersion < existing.clientRecordVersion) return existing.mirrorId
            leave(existing.type, existing.startMillis, existing.endMillis, existing.syncState, existing.lastModifiedMillis)
            store(encoded.toRow(existing.mirrorId, existing.hcId).copyRow(localId = existing.localId))
            return existing.mirrorId
        }
        val mirrorId = UUID.randomUUID().toString()
        store(encoded.toRow(mirrorId, null).copyRow(clientRecordId = clientId ?: LocalClientIdPrefix + mirrorId))
        return mirrorId
    }

    /** A change to a record the app knows by either id. One the copy does not hold is taken as Health Connect's. */
    private suspend fun storeUpdate(record: Record) {
        val id = record.metadata.id
        val existing = records.byAnyId(id)
        val encoded = MirrorRecordCodec.encode(record)
        if (existing == null) {
            store(encoded.toRow(mirrorId = id, hcId = id))
            return
        }
        // A record not yet in Health Connect keeps the client id it will be inserted under.
        val clientId = record.metadata.clientRecordId ?: existing.clientRecordId.takeIf { existing.hcId == null }
        leave(existing.type, existing.startMillis, existing.endMillis, existing.syncState, existing.lastModifiedMillis)
        store(encoded.toRow(existing.mirrorId, existing.hcId).copyRow(clientRecordId = clientId, localId = existing.localId))
    }

    /** The rows leave the copy now; Health Connect is told by the outbox. */
    private suspend fun storeDelete(type: MirrorRecordType, ids: List<String>, clientIds: List<String>) {
        val tombstones = ArrayList<MirrorTombstoneEntity>()
        val now = nowMillis()
        for (id in ids) {
            val row = records.byAnyId(id)
            if (row == null) {
                tombstones += MirrorTombstoneEntity(type = type.code, hcId = id, clientRecordId = null, createdMillis = now)
                continue
            }
            drop(row)
            row.hcId?.let { tombstones += MirrorTombstoneEntity(type = type.code, hcId = it, clientRecordId = null, createdMillis = now) }
        }
        for (chunk in clientIds.chunked(MirrorRecordDao.MaxBoundIds)) {
            val rows = records.byClientRecordIds(type.code, chunk).filter { it.originPackage == ownPackage }
            rows.forEach { row ->
                drop(row)
                row.hcId?.let { tombstones += MirrorTombstoneEntity(type = type.code, hcId = it, clientRecordId = null, createdMillis = now) }
            }
            val found = rows.mapNotNull { it.clientRecordId }.toSet()
            chunk.filterNot { it in found }.forEach { clientId ->
                tombstones += MirrorTombstoneEntity(type = type.code, hcId = null, clientRecordId = clientId, createdMillis = now)
            }
        }
        if (tombstones.isNotEmpty()) database!!.outboxDao().addTombstones(tombstones)
    }

    private suspend fun store(row: MirrorRecordEntity) {
        val pending = row.stampedBy(ownPackage, nowMillis()).copyRow(syncState = SyncState.Pending, pushError = null)
        records.upsert(listOf(pending))
        MirrorRecordType.ofCode(pending.type)?.let { aggregates?.recordsChanged(it, pending.startMillis, pending.endMillis) }
    }

    private suspend fun drop(row: MirrorRecordEntity) {
        records.deleteByMirrorIds(listOf(row.mirrorId))
        leave(row.type, row.startMillis, row.endMillis, row.syncState, row.lastModifiedMillis)
    }

    /**
     * A record leaves the span it had, moved or deleted: the totals there counted it. When its last
     * change still waited, Health Connect has it somewhere else again, and a total asked since that
     * change counted it there.
     */
    private suspend fun leave(typeCode: Int, startMillis: Long, endMillis: Long, syncState: Int, lastModifiedMillis: Long) {
        val sink = aggregates ?: return
        val type = MirrorRecordType.ofCode(typeCode) ?: return
        sink.recordsChanged(type, startMillis, endMillis)
        if (syncState == SyncState.Pending) sink.askedWhileWaiting(type, lastModifiedMillis)
    }

    /** Tells the app, then gives Health Connect what it can take now. What it cannot waits. */
    private suspend fun afterLocalWrite() {
        onLocalWrite()
        runCatching { outbox?.push() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }

    private suspend fun forgetDeleted(type: MirrorRecordType, ids: List<String>, clientIds: List<String>) {
        val byId = ids.mapNotNull { records.byAnyId(it) }
        val byClientId = clientIds.chunked(MirrorRecordDao.MaxBoundIds).flatMap { chunk ->
            records.byClientRecordIds(type.code, chunk).filter { it.originPackage == ownPackage }
        }
        (byId + byClientId).distinctBy { it.mirrorId }.forEach { drop(it) }
    }

    private fun ownRow(record: Record, id: String): MirrorRecordEntity? {
        if (id.isEmpty() || MirrorRecordType.of(record::class) == null) return null
        val written = MirrorRecordCodec.encode(record).toRow(mirrorId = id, hcId = id)
        return written.stampedBy(ownPackage, nowMillis())
    }

    private suspend fun copy(rows: List<MirrorRecordEntity>) {
        if (rows.isEmpty()) return
        records.upsert(rows)
        for (row in rows) {
            val type = MirrorRecordType.ofCode(row.type) ?: continue
            aggregates?.recordsChanged(type, row.startMillis, row.endMillis)
        }
    }

    private suspend fun <R> fromSource(call: suspend () -> R): R {
        requireHealthConnectAllowed()
        return call()
    }

    /** True when every record of [type] starting at or after [fromMillis] is in the copy. */
    private suspend fun isCovered(type: MirrorRecordType, fromMillis: Long): Boolean {
        // Health Connect cannot be asked: what the copy holds is the best answer there is.
        if (partialCopyAllowed()) return true
        val state = coverage.typeState(type.code) ?: return false
        if (state.complete) return true
        val coveredFrom = state.coveredFromMillis ?: return false
        return fromMillis >= coveredFrom
    }

    /**
     * One page. Rows are scanned in order and kept when they pass the filters SQL does not
     * apply; the cursor is the last row scanned, so a page cut short by a filter loses nothing.
     */
    private suspend fun <T : Record> readPage(
        type: MirrorRecordType,
        request: ReadRecordsRequest<T>,
        range: QueryRange,
        cursor: PageCursor?,
    ): ReadRecordsResponse<T> {
        val pageSize = request.pageSize.coerceIn(1, MaxPageSize)
        val origins = request.dataOriginFilter.map { it.packageName }.toSet()
        val kept = ArrayList<T>(minOf(pageSize, InitialCapacity))
        var position = cursor ?: PageCursor.start(request.ascendingOrder)
        // Asked once a page, and only for a range in local time.
        val zone = if (range.isLocal) zone() else null
        var queryNanos = 0L
        var decodeNanos = 0L
        var next: String? = null
        while (kept.size < pageSize) {
            val queried = System.nanoTime()
            val rows = scan(type, request.ascendingOrder, range, position, pageSize)
            val decoding = System.nanoTime()
            queryNanos += decoding - queried
            var last: MirrorRecordEntity? = null
            for (row in rows) {
                last = row
                if (origins.isNotEmpty() && row.originPackage !in origins) continue
                if (zone != null && !range.matchesLocalStart(row, zone)) continue
                @Suppress("UNCHECKED_CAST")
                kept += row.toRecord() as T
                if (kept.size == pageSize) break
            }
            last?.let { position = PageCursor(it.startMillis, it.rowId) }
            decodeNanos += System.nanoTime() - decoding
            if (rows.size < pageSize && kept.size < pageSize || rows.isEmpty()) break
            if (kept.size == pageSize) next = position.encode()
        }
        trace?.invoke(
            "mirror.readPage type=${type.name} records=${kept.size} " +
                "queryMs=${queryNanos / 1_000_000} decodeMs=${decodeNanos / 1_000_000}",
        )
        return HealthRecordInternals.readRecordsResponse(kept, next)
    }

    private suspend fun scan(
        type: MirrorRecordType,
        ascending: Boolean,
        range: QueryRange,
        position: PageCursor,
        limit: Int,
    ): List<MirrorRecordEntity> =
        if (ascending) {
            records.pageAscending(type.code, range.fromMillis, range.toMillis, position.startMillis, position.rowId, limit)
        } else {
            records.pageDescending(type.code, range.fromMillis, range.toMillis, position.startMillis, position.rowId, limit)
        }

    companion object {
        /** Marks a page token as this copy's. Health Connect's own tokens are numbers. */
        const val TokenPrefix = "mirror:"

        /** Health Connect's own largest page. */
        const val MaxPageSize = 5_000

        private const val InitialCapacity = 256

        /** Rows per query of [readOverlapping]. */
        private const val OverlapPageSize = 1_000

        /** The client id the copy gives a record written without one. */
        const val LocalClientIdPrefix = "openvitals_local_"
    }
}

/** Where a page ends: the start and row of the last row scanned. */
private data class PageCursor(val startMillis: Long, val rowId: Long) {
    fun encode(): String = "${MirrorHealthConnectClient.TokenPrefix}$startMillis:$rowId"

    companion object {
        fun start(ascending: Boolean) =
            if (ascending) PageCursor(Long.MIN_VALUE, 0) else PageCursor(Long.MAX_VALUE, Long.MAX_VALUE)

        fun parse(token: String): PageCursor {
            val parts = token.removePrefix(MirrorHealthConnectClient.TokenPrefix).split(':')
            require(parts.size == 2) { "not a page token of the local copy" }
            return PageCursor(parts[0].toLong(), parts[1].toLong())
        }
    }
}

/**
 * The span a read asks for, in epoch millis, `[fromMillis, toMillis)`. A range in local time is
 * widened by the largest zone offset either way for SQL, then matched exactly on each row.
 */
private class QueryRange(
    val fromMillis: Long,
    val toMillis: Long,
    private val localStart: java.time.LocalDateTime?,
    private val localEnd: java.time.LocalDateTime?,
) {
    val isLocal = localStart != null || localEnd != null

    /** A row's local start is its start at its own offset, or at the phone's zone when it has none. */
    fun matchesLocalStart(row: MirrorRecordEntity, zone: ZoneId): Boolean {
        if (!isLocal) return true
        val start = Instant.ofEpochMilli(row.startMillis)
        val offset = row.startOffsetSeconds?.let(java.time.ZoneOffset::ofTotalSeconds) ?: zone.rules.getOffset(start)
        val local = java.time.LocalDateTime.ofInstant(start, offset)
        if (localStart != null && local.isBefore(localStart)) return false
        if (localEnd != null && !local.isBefore(localEnd)) return false
        return true
    }

    companion object {
        private const val WidestOffsetMillis = 18L * 60 * 60 * 1000

        fun of(filter: TimeRangeFilter): QueryRange {
            val localStart = filter.localStartTime
            val localEnd = filter.localEndTime
            if (localStart != null || localEnd != null) {
                return QueryRange(
                    fromMillis = localStart?.toInstant(java.time.ZoneOffset.UTC)?.toEpochMilli()
                        ?.minus(WidestOffsetMillis) ?: Long.MIN_VALUE,
                    toMillis = localEnd?.toInstant(java.time.ZoneOffset.UTC)?.toEpochMilli()
                        ?.plus(WidestOffsetMillis) ?: Long.MAX_VALUE,
                    localStart = localStart,
                    localEnd = localEnd,
                )
            }
            return QueryRange(
                fromMillis = filter.startTime?.toEpochMilli() ?: Long.MIN_VALUE,
                toMillis = filter.endTime?.toEpochMilli() ?: Long.MAX_VALUE,
                localStart = null,
                localEnd = null,
            )
        }
    }
}
