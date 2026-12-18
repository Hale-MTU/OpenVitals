package tech.mmarca.openvitals.healthconnect

import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import kotlin.reflect.KClass

/**
 * Page-streamed read of every record of a type in a range, for phone-to-phone sync. It reads the
 * local copy, Health Connect where the copy does not reach yet, so a sync sends what the app holds,
 * records written here and not yet in Health Connect included.
 * Streamed, not accumulated: a year pinned small heaps at their limit. A
 * page failure throws rather than truncating: a short stream once reported
 * a complete transfer. [action] runs outside the logging envelope.
 */
internal class SyncRecordsReader(private val support: HealthConnectReaderSupport) {

    @Suppress("UNCHECKED_CAST")
    suspend fun forEachRecordPage(
        recordType: KClass<out Record>,
        start: Instant,
        end: Instant,
        action: suspend (List<Record>) -> Unit,
    ) {
        val filter = TimeRangeFilter.between(start, end)
        var pageToken: String? = null
        do {
            val response = support.withLoggingOrThrow(
                "readSyncRecordPage[${recordType.simpleName}]",
            ) {
                support.client().readRecords(
                    ReadRecordsRequest(
                        recordType = recordType as KClass<Record>,
                        timeRangeFilter = filter,
                        pageSize = SYNC_READ_PAGE_SIZE,
                        pageToken = pageToken,
                    ),
                )
            }
            if (response.records.isNotEmpty()) action(response.records)
            pageToken = response.pageToken
        } while (pageToken != null)
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun findMatchingImportedClientRecordIds(
        recordType: KClass<out Record>,
        start: Instant,
        end: Instant,
        wantedIds: Set<String>,
        ownPackage: String,
    ): Set<String> {
        if (wantedIds.isEmpty()) return emptySet()
        val typedRecordType = recordType as KClass<Record>
        val matches = mutableSetOf<String>()
        var pageToken: String? = null
        do {
            val response = support.withHealthConnectOrThrow("findMatchingImportedClientRecordIds") {
                support.source().readRecords(
                    ReadRecordsRequest(
                        recordType = typedRecordType,
                        timeRangeFilter = TimeRangeFilter.between(start, end),
                        dataOriginFilter = setOf(DataOrigin(ownPackage)),
                        pageSize = SYNC_READ_PAGE_SIZE,
                        pageToken = pageToken,
                    ),
                )
            }
            for (record in response.records) {
                val clientRecordId = record.metadata.clientRecordId ?: continue
                // No namespace filter: [wantedIds] is the authority. A hardcoded
                // "apple_health_" check here once hid every CSV duplicate.
                if (record.metadata.dataOrigin.packageName == ownPackage && clientRecordId in wantedIds) {
                    matches += clientRecordId
                }
            }
            if (matches.size == wantedIds.size) break
            pageToken = response.pageToken
        } while (!pageToken.isNullOrBlank())
        return matches
    }

    private companion object {
        const val SYNC_READ_PAGE_SIZE = 1000
    }
}
