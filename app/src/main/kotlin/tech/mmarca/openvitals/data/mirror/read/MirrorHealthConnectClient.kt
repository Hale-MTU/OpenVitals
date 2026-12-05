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
import tech.mmarca.openvitals.data.mirror.db.stampedBy
import tech.mmarca.openvitals.data.mirror.db.toRow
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
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : HealthConnectClient by source {

    override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> {
        val type = MirrorRecordType.of(request.recordType) ?: return fromSource { source.readRecords(request) }
        val token = request.pageToken
        if (token != null && !token.startsWith(TokenPrefix)) return fromSource { source.readRecords(request) }
        val range = QueryRange.of(request.timeRangeFilter)
        if (token == null && !isCovered(type, range.fromMillis)) return fromSource { source.readRecords(request) }
        return readPage(type, request, range, token?.let(PageCursor::parse))
    }

    override suspend fun <T : Record> readRecord(recordType: KClass<T>, recordId: String): ReadRecordResponse<T> {
        val type = MirrorRecordType.of(recordType) ?: return fromSource { source.readRecord(recordType, recordId) }
        val row = records.byMirrorId(recordId)
        if (row == null || row.type != type.code) return fromSource { source.readRecord(recordType, recordId) }
        @Suppress("UNCHECKED_CAST")
        return ReadRecordResponse(row.toRecord() as T)
    }

    /**
     * Writes go to Health Connect, and what it took is copied at once with the id it gave, this
     * app as the writer and now as the last change. The change log brings Health Connect's own
     * version on the next pull.
     */
    override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
        val response = source.insertRecords(records)
        val rows = records.zip(response.recordIdsList).mapNotNull { (record, id) -> ownRow(record, id) }
        copy(rows)
        return response
    }

    override suspend fun updateRecords(records: List<Record>) {
        source.updateRecords(records)
        copy(records.mapNotNull { record -> ownRow(record, record.metadata.id) })
    }

    override suspend fun deleteRecords(
        recordType: KClass<out Record>,
        recordIdsList: List<String>,
        clientRecordIdsList: List<String>,
    ) {
        source.deleteRecords(recordType, recordIdsList, clientRecordIdsList)
        val type = MirrorRecordType.of(recordType) ?: return
        val byId = recordIdsList.chunked(MirrorRecordDao.MaxBoundIds).flatMap { chunk ->
            chunk.mapNotNull { records.byMirrorId(it) }
        }
        val byClientId = clientRecordIdsList.chunked(MirrorRecordDao.MaxBoundIds).flatMap { chunk ->
            records.byClientRecordIds(type.code, chunk).filter { it.originPackage == ownPackage }
        }
        val gone = (byId + byClientId).distinctBy { it.mirrorId }
        gone.forEach { row -> aggregates?.recordsChanged(type, row.startMillis, row.endMillis) }
        gone.map { it.mirrorId }.chunked(MirrorRecordDao.MaxBoundIds).forEach { records.deleteByMirrorIds(it) }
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
        val state = states.typeState(type.code) ?: return false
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
        while (kept.size < pageSize) {
            val rows = scan(type, request.ascendingOrder, range, position, pageSize)
            for (row in rows) {
                position = PageCursor(row.startMillis, row.rowId)
                if (origins.isNotEmpty() && row.originPackage !in origins) continue
                if (!range.matchesLocalStart(row, zone())) continue
                @Suppress("UNCHECKED_CAST")
                kept += row.toRecord() as T
                if (kept.size == pageSize) break
            }
            if (rows.size < pageSize && kept.size < pageSize) return ReadRecordsResponse(kept, null)
            if (rows.isEmpty()) return ReadRecordsResponse(kept, null)
        }
        return ReadRecordsResponse(kept, position.encode())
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
    private val isLocal = localStart != null || localEnd != null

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
