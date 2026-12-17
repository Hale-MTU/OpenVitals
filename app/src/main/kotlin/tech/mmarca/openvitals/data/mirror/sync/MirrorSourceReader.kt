package tech.mmarca.openvitals.data.mirror.sync

import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import java.time.Instant
import kotlin.reflect.KClass

/** The pull's reads of Health Connect's records: past the copy, under the strict guard. */
internal class MirrorSourceReader(private val support: HealthConnectReaderSupport) {

    /** Every record of [type] in [filter], all its pages. */
    suspend fun read(type: MirrorRecordType, filter: TimeRangeFilter): List<Record> {
        val out = ArrayList<Record>()
        var pageToken: String? = null
        do {
            val response = support.withHealthConnectOrThrow("mirrorBackfill[${type.name}]") {
                support.source().readRecords(
                    ReadRecordsRequest(
                        recordType = type.recordClass.asRecordClass(),
                        timeRangeFilter = filter,
                        pageSize = ReadPageSize,
                        pageToken = pageToken,
                    ),
                )
            }
            out += response.records
            pageToken = response.pageToken
        } while (pageToken != null)
        return out
    }

    /** When the newest record of [type] that starts before [beforeMillis] starts, or null when there is none. */
    suspend fun newestBefore(type: MirrorRecordType, beforeMillis: Long): Long? {
        val last = support.withHealthConnectOrThrow("mirrorNewest[${type.name}]") {
            support.source().readRecords(
                ReadRecordsRequest(
                    recordType = type.recordClass.asRecordClass(),
                    timeRangeFilter = TimeRangeFilter.before(Instant.ofEpochMilli(beforeMillis)),
                    ascendingOrder = false,
                    pageSize = 1,
                ),
            ).records.firstOrNull()
        }
        return last?.let { HealthRecordInternals.startTime(it).toEpochMilli() }
    }

    private companion object {
        const val ReadPageSize = 1_000
    }
}

@Suppress("UNCHECKED_CAST")
private fun KClass<out Record>.asRecordClass(): KClass<Record> = this as KClass<Record>
