package tech.mmarca.openvitals.features.imports.applehealth

import android.util.Log
import androidx.health.connect.client.records.Record
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.data.repository.AppleHealthImportRepository
import tech.mmarca.openvitals.data.repository.isDuplicateClientRecordFailure
import tech.mmarca.openvitals.features.imports.ImportQuotaPauses
import tech.mmarca.openvitals.features.imports.writeUntilAccepted
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff

private const val MaxConcurrentDuplicateCheckQueries = 4
private const val MaxDuplicateCheckSpanSeconds = 6L * 60L * 60L

/** Health Connect may hold this record under its id or under the one an earlier release gave it. */
internal val ConvertedAppleRecord.clientRecordId: String?
    get() = record.metadata.clientRecordId?.takeIf { it.isNotBlank() }

internal val ConvertedAppleRecord.knownClientRecordIds: List<String>
    get() = listOfNotNull(clientRecordId, legacyClientRecordId)

internal data class AppleHealthInsertionResult(
    val imported: Int = 0,
    val duplicates: Int = 0,
    val failed: Int = 0,
    val quotaPauses: Int = 0,
    val quotaWaitMillis: Long = 0L,
)

/**
 * Health Connect kept refusing batch writes for quota through the whole pause
 * budget. Carries the pause tally — counts only — into the failure report. The
 * checkpoint still points at the last committed batch, so a later run resumes
 * here instead of starting over.
 */
internal class AppleHealthImportQuotaExhaustedException(
    cause: Throwable,
    val quotaPauses: Int,
    val quotaWaitMillis: Long,
) : Exception(
    "Health Connect's write quota was still spent after $quotaPauses pause(s) totalling " +
        "${quotaWaitMillis / 1_000L}s. The batch was not written; run the import again " +
        "later to resume from the last checkpoint.",
    cause,
)

/**
 * Inserts one converted batch. A refusal for quota pauses through [pauses] and
 * writes the SAME batch again; only when the pause budget is spent without an
 * accepted write does it throw [AppleHealthImportQuotaExhaustedException], so the
 * checkpoint stays resumable and the failure never falls into the per-record
 * retry. Any other batch failure keeps the old behavior: the atomic batch is
 * retried record by record, so one bad record costs one record.
 */
internal suspend fun insertConvertedRecords(
    importRepository: AppleHealthImportRepository,
    pauses: ImportQuotaPauses,
    records: List<ConvertedAppleRecord>,
    addDiagnostic: (AppleHealthImportDiagnostic) -> Unit,
    typeStats: MutableMap<String, MutableAppleImportTypeStats>,
    importLogs: MutableList<String>,
): AppleHealthInsertionResult {
    if (records.isEmpty()) return AppleHealthInsertionResult()
    // Cancellable: a stop from the system used to look like a failed batch. Up to 300
    // records were then counted as failed and the checkpoint moved past them.
    val batchError = writeUntilAccepted(pauses) {
        runCatchingCancellable { importRepository.insertImportedRecords(records.map { it.record }) }.getOrThrow()
    }
    if (batchError == null) {
        records.forEach { converted ->
            typeStats.getOrPut(converted.appleType) { MutableAppleImportTypeStats() }.imported += 1
        }
        return AppleHealthInsertionResult(
            imported = records.size,
            quotaPauses = pauses.takeCount(),
            quotaWaitMillis = pauses.takeWaitMillis(),
        )
    }
    if (HealthConnectRateLimitBackoff.isRateLimitFailure(batchError)) {
        val quotaPauses = pauses.takeCount()
        val quotaWaitMillis = pauses.takeWaitMillis()
        importLogs.addImportError(
            "Batch insert rate limited count=${records.size}; quota pause budget spent " +
                "pauses=$quotaPauses waitedMs=$quotaWaitMillis; not retrying",
            batchError,
        )
        throw AppleHealthImportQuotaExhaustedException(batchError, quotaPauses, quotaWaitMillis)
    }
    importLogs.addImportError("Batch insert failed count=${records.size}; retrying individually", batchError)

    return records.fold(
        AppleHealthInsertionResult(quotaPauses = pauses.takeCount(), quotaWaitMillis = pauses.takeWaitMillis()),
    ) { result, converted ->
        runCatchingCancellable { importRepository.insertImportedRecords(listOf(converted.record)) }
            .fold(
                onSuccess = {
                    typeStats.getOrPut(converted.appleType) { MutableAppleImportTypeStats() }.imported += 1
                    result.copy(imported = result.imported + 1)
                },
                onFailure = { error ->
                    val duplicate = error.isDuplicateClientRecordFailure()
                    val stats = typeStats.getOrPut(converted.appleType) { MutableAppleImportTypeStats() }
                    if (duplicate) {
                        stats.duplicateSkipped += 1
                        addDiagnostic(
                            converted.diagnostic(
                                "duplicate_rejected",
                                "Health Connect rejected this as an existing clientRecordId.",
                            ),
                        )
                        result.copy(duplicates = result.duplicates + 1)
                    } else {
                        stats.failed += 1
                        importLogs.addImportError(
                            "Record insert failed appleType=${converted.appleType} target=${converted.targetType}",
                            error,
                        )
                        // One line per kind of failure, so the summary groups them.
                        addDiagnostic(
                            converted.diagnostic(
                                reasonCode = "insert_failed",
                                detail = AppleHealthImportErrorFormatter.summary(error),
                            ),
                        )
                        result.copy(failed = result.failed + 1)
                    }
                },
            )
    }
}

/**
 * The ids Health Connect already holds for [records], looked up in disjoint
 * chunks per type and time span so they run concurrently. A lookup that fails
 * — a missing read permission, or a quota on the read side — only costs the
 * count: the failure is logged and those records are treated as not present,
 * and written all the same, since Health Connect upserts. No pause: the write
 * does not depend on this read, and pausing a read would fight the write quota.
 */
internal suspend fun findExistingClientRecordIds(
    importRepository: AppleHealthImportRepository,
    records: List<ConvertedAppleRecord>,
    importLogs: MutableList<String>,
): Set<String> {
    // Disjoint queries, unioned, so they run concurrently. Low parallelism for rate limits.
    val queries = records
        .filter { it.knownClientRecordIds.isNotEmpty() }
        .groupBy { it.recordType }
        .flatMap { (recordType, grouped) ->
            grouped.chunkForDuplicateCheck(MaxDuplicateCheckSpanSeconds).map { chunk -> recordType to chunk }
        }
    val semaphore = Semaphore(MaxConcurrentDuplicateCheckQueries)
    return coroutineScope {
        queries.map { (recordType, chunk) ->
            async {
                semaphore.withPermit {
                    val wantedIds = chunk.flatMapTo(mutableSetOf()) { it.knownClientRecordIds }
                    val start = chunk.minOfOrNull { it.sourceTimeRange.start }?.minusSeconds(1)
                        ?: return@withPermit emptySet()
                    val end = chunk.maxOfOrNull { it.sourceTimeRange.end }?.plusSeconds(1)
                        ?: return@withPermit emptySet()
                    runCatchingCancellable {
                        importRepository.findMatchingImportedClientRecordIds(
                            recordType = recordType,
                            start = start,
                            end = end,
                            wantedIds = wantedIds,
                        )
                    }.getOrElse { error ->
                        importLogs.addImportError(
                            "Existing clientRecordId lookup failed " +
                                "recordType=${recordType.qualifiedName} wanted=${wantedIds.size}",
                            error,
                        )
                        emptySet()
                    }
                }
            }
        }.awaitAll().flatMapTo(mutableSetOf()) { it }
    }
}

internal fun List<ConvertedAppleRecord>.chunkForDuplicateCheck(maxSpanSeconds: Long): List<List<ConvertedAppleRecord>> {
    if (isEmpty()) return emptyList()
    val sorted = sortedBy { it.sourceTimeRange.start }
    val chunks = mutableListOf<MutableList<ConvertedAppleRecord>>()
    var current = mutableListOf(sorted.first())
    var chunkStart = sorted.first().sourceTimeRange.start

    for (index in 1 until sorted.size) {
        val record = sorted[index]
        if (record.sourceTimeRange.start.epochSecond - chunkStart.epochSecond > maxSpanSeconds) {
            chunks += current
            current = mutableListOf(record)
            chunkStart = record.sourceTimeRange.start
        } else {
            current += record
        }
    }
    chunks += current
    return chunks
}

internal fun MutableList<String>.addImportInfo(message: String) {
    add("${Instant.now()} [INFO] $message")
    debugImportLog(message)
}

internal fun MutableList<String>.addImportWarning(message: String) {
    add("${Instant.now()} [WARN] $message")
    debugImportLog(message)
}

internal fun MutableList<String>.addImportError(message: String, error: Throwable) {
    add("${Instant.now()} [ERROR] $message\n" + AppleHealthImportErrorFormatter.details(error))
}

private fun debugImportLog(message: String) {
    runCatching { Log.d(AppleHealthImportWorker.LogTag, message) }
}
