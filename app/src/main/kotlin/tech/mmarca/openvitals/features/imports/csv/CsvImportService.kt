package tech.mmarca.openvitals.features.imports.csv

import tech.mmarca.openvitals.core.privacy.PrivacyRedactor
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.data.repository.AppleHealthImportRepository
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.data.repository.contract.CycleJournalRepository
import tech.mmarca.openvitals.data.repository.contract.FoodRepository
import tech.mmarca.healthcalculations.model.CycleJournalEntry

/**
 * Records per insert call. Each insert also hands Health Connect what waits in the local copy,
 * so a batch is one Health Connect write, not one per record.
 */
const val CSV_WRITE_BATCH_SIZE = 300

/** Ids per existing-record lookup. 500 daily weigh-ins is about 1.4 years. */
const val CSV_DUPLICATE_LOOKUP_CHUNK = 500

/** A cooperative cancel flag the UI flips; checked at row and batch boundaries. */
class CsvImportCancellation {
    @Volatile
    private var cancelled = false

    val isCancelled: Boolean get() = cancelled

    fun cancel() {
        cancelled = true
    }
}

/**
 * Runs a CSV import: stream rows, convert, count what is present, write in
 * batches, tally. In-process, not a foreground service: a CSV is bounded by
 * how often a human stands on a scale, and this way it runs during a recording.
 *
 * Records are saved in the local copy of Health Connect, which gives them to
 * Health Connect as fast as it takes them, during the run and after it. A rate
 * limit there never reaches the run, so a large file does not wait on it.
 *
 * Records go through the import repository; the workouts of the app's own
 * export go through the activity repository, in batches of their own, through
 * [CsvWorkoutWriter]. Saved foods go to the food catalog on this phone, through
 * [CsvFoodWriter].
 */
@Singleton
class CsvImportService @Inject constructor(
    private val importRepository: AppleHealthImportRepository,
    private val journalRepository: CycleJournalRepository,
    private val activityRepository: ActivityRepository,
    private val foodRepository: FoodRepository,
) {
    private val reader = CsvTableReader()

    /**
     * Imports [source] under [plan]. [totalBytes] is only the progress
     * denominator. Never throws: every failure becomes a [CsvImportResult].
     */
    suspend fun run(
        source: CsvInputSource,
        totalBytes: Long,
        dialect: CsvDialect,
        plan: CsvImportPlan,
        hasHeaderRow: Boolean = true,
        onProgress: (CsvImportProgress) -> Unit = {},
        cancellation: CsvImportCancellation? = null,
    ): CsvImportResult = withContext(Dispatchers.IO) {
        var progress = CsvImportProgress(totalBytes = totalBytes)
        val diagnostics = mutableListOf<CsvImportDiagnostic>()
        val counts = mutableMapOf<CsvImportDiagnosticReason, Int>()

        fun record(diagnostic: CsvImportDiagnostic) {
            counts[diagnostic.reason] = (counts[diagnostic.reason] ?: 0) + 1
            if (diagnostics.size < CSV_MAX_RETAINED_DIAGNOSTICS) {
                diagnostics += diagnostic
            }
        }

        // Guards against one file listing the same measurement twice. Nutrition
        // records are numbered instead: two foods at one instant are both eaten.
        val seenIds = mutableSetOf<String>()
        val nutritionOccurrences = CsvNutritionOccurrences()
        val foodIdentities = CsvFoodIdentities()
        val pending = mutableListOf<CsvConvertedRecord>()

        val convert: (CsvRow) -> CsvRowConversion = when (plan) {
            is CsvImportPlan.Columns -> when (plan.mapping.target) {
                CsvImportTarget.HEALTH_CONNECT -> { row -> convertCsvRow(row, plan.mapping, nutritionOccurrences) }
                CsvImportTarget.SAVED_FOODS -> { row -> convertCsvFoodRow(row, plan.mapping, foodIdentities) }
            }
            is CsvImportPlan.Drip -> { row -> convertDripRow(row, plan.plan) }
            is CsvImportPlan.Workouts -> { row -> convertWorkoutRow(row, plan.plan) }
        }

        // The error goes into the report the user shares, so it is masked once, here.
        fun finish(outcome: CsvImportOutcome, error: String? = null): CsvImportResult =
            CsvImportResult(
                outcome = outcome,
                progress = progress,
                diagnostics = diagnostics.toList(),
                diagnosticCounts = counts.toMap(),
                error = PrivacyRedactor.maskMessage(error),
            )

        val workouts = CsvWorkoutWriter(activityRepository, importRepository, ::record)
        val foods = CsvFoodWriter(foodRepository)

        /** The outcome a flush that stops the run ends with. */
        fun stoppedBy(flush: FlushOutcome): CsvImportResult {
            progress = progress.apply(flush)
            onProgress(progress)
            return finish(CsvImportOutcome.FAILED, error = flush.error)
        }

        var stopped: CsvImportResult? = null
        try {
            reader.rows(source, dialect = dialect, hasHeaderRow = hasHeaderRow)
                .collect { row ->
                    if (cancellation?.isCancelled == true) {
                        progress = progress.apply(flush(pending, ::record)).apply(workouts.flush()).apply(foods.flush())
                        onProgress(progress)
                        stopped = finish(CsvImportOutcome.CANCELLED)
                        throw StopCollecting
                    }

                    val conversion = convert(row)
                    conversion.diagnostics.forEach(::record)
                    // OpenVitals' own table, not Health Connect: written at once, outside the batches.
                    val journalWritten = conversion.journalEntry?.let { writeJournalEntry(it) } == true
                    progress = progress.tally(row, conversion, journalWritten)

                    for (candidate in conversion.records) {
                        if (seenIds.add(candidate.clientRecordId)) pending += candidate
                    }
                    conversion.activity?.let { workouts.add(it, row.rowNumber) }
                    conversion.food?.let(foods::add)

                    if (pending.size >= CSV_WRITE_BATCH_SIZE) {
                        val flush = flush(pending, ::record)
                        if (flush.stopsTheRun) {
                            stopped = stoppedBy(flush)
                            throw StopCollecting
                        }
                        progress = progress.apply(flush)
                    }
                    if (workouts.isFull) {
                        val flush = workouts.flush()
                        if (flush.stopsTheRun) {
                            stopped = stoppedBy(flush)
                            throw StopCollecting
                        }
                        progress = progress.apply(flush)
                    }
                    if (foods.isFull) progress = progress.apply(foods.flush())
                    onProgress(progress)
                }
            stopped?.let { return@withContext it }

            val recordsFlush = flush(pending, ::record)
            if (recordsFlush.stopsTheRun) {
                return@withContext stoppedBy(recordsFlush)
            }
            progress = progress.apply(recordsFlush)
            val workoutsFlush = workouts.flush()
            if (workoutsFlush.stopsTheRun) {
                return@withContext stoppedBy(workoutsFlush)
            }
            progress = progress.apply(workoutsFlush).apply(foods.flush())
            onProgress(progress)
            finish(CsvImportOutcome.COMPLETED)
        } catch (stop: StopCollectingException) {
            // The result was assembled before aborting the collection.
            stopped ?: finish(CsvImportOutcome.FAILED, error = "Import stopped unexpectedly.")
        } catch (error: CsvReadException) {
            finish(CsvImportOutcome.FAILED, error = error.message)
        } catch (error: Exception) {
            finish(CsvImportOutcome.FAILED, error = error.toString())
        }
    }

    /** Lays [imported] over the day's journal entry. True when the day changed. */
    private suspend fun writeJournalEntry(imported: CycleJournalEntry): Boolean {
        val existing = journalRepository.entry(imported.date)
        val merged = mergeDripJournalEntry(existing, imported) ?: return false
        journalRepository.save(merged)
        return true
    }

    /**
     * Writes [pending]. Counts ids already in Health Connect first, to
     * report only; the write happens either way, since Health Connect upserts.
     */
    private suspend fun flush(
        pending: MutableList<CsvConvertedRecord>,
        record: (CsvImportDiagnostic) -> Unit,
    ): FlushOutcome {
        if (pending.isEmpty()) return FlushOutcome()
        val batch = pending.toList()
        pending.clear()

        val presence = countExisting(batch)
        val alreadyPresent = presence.found
        val unchecked = presence.unchecked

        val batchError = runCatchingWrite { importRepository.insertImportedRecords(batch.map { it.record }) }
        if (batchError == null) {
            return FlushOutcome(written = batch.size, alreadyPresent = alreadyPresent, presenceUnchecked = unchecked)
        }

        // The batch is atomic and the failure names no record. Retry singly.
        var written = 0
        var rejected = 0
        for (single in batch) {
            val singleError = runCatchingWrite { importRepository.insertImportedRecords(listOf(single.record)) }
            if (singleError == null) {
                written++
            } else {
                rejected++
                record(
                    CsvImportDiagnostic(
                        rowNumber = 0,
                        reason = CsvImportDiagnosticReason.WRITE_FAILED,
                        detail = "${single.targetType}: ${PrivacyRedactor.describe(singleError)}",
                    ),
                )
            }
        }
        return FlushOutcome(written = written, rejected = rejected, alreadyPresent = alreadyPresent, presenceUnchecked = unchecked)
    }

    /**
     * How many of [batch]'s ids Health Connect holds. A lookup that fails, for
     * a missing read permission say, only costs the count: its records are
     * reported as unchecked and written all the same.
     */
    private suspend fun countExisting(batch: List<CsvConvertedRecord>): PresenceCount {
        var total = 0
        var unchecked = 0
        for ((recordType, records) in batch.groupBy { it.recordType }) {
            var start = 0
            while (start < records.size) {
                val chunk = records.subList(start, minOf(start + CSV_DUPLICATE_LOOKUP_CHUNK, records.size))
                start += CSV_DUPLICATE_LOOKUP_CHUNK
                val times = chunk.map { it.instant }.sorted()
                if (times.isEmpty()) continue
                val found = runCatching {
                    importRepository.findMatchingImportedClientRecordIds(
                        recordType = recordType,
                        start = times.first().minusSeconds(1),
                        end = times.last().plusSeconds(1),
                        wantedIds = chunk.mapTo(mutableSetOf()) { it.clientRecordId },
                    )
                }.getOrNull()
                if (found != null) total += found.size else unchecked += chunk.size
            }
        }
        return PresenceCount(found = total, unchecked = unchecked)
    }
}

/** Runs [write]. Null on success, else what it threw; a cancellation is thrown on. */
internal suspend fun runCatchingWrite(write: suspend () -> Unit): Throwable? = try {
    write()
    null
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    error
}

internal data class PresenceCount(val found: Int, val unchecked: Int)

/** What one flush did, and whether it ended the run. */
internal data class FlushOutcome(
    val written: Int = 0,
    val alreadyPresent: Int = 0,
    val presenceUnchecked: Int = 0,
    val rejected: Int = 0,
    val error: String? = null,
    /** A refusal no row can be blamed for, a missing write permission: the run fails here. */
    val failure: Throwable? = null,
) {
    val stopsTheRun: Boolean get() = failure != null
}

internal fun CsvImportProgress.apply(flush: FlushOutcome): CsvImportProgress = copy(
    written = written + flush.written,
    alreadyPresent = alreadyPresent + flush.alreadyPresent,
    presenceUnchecked = presenceUnchecked + flush.presenceUnchecked,
    rejected = rejected + flush.rejected,
)

/** One row read: every row lands in exactly one of imported, rejected, or nothing to import. */
private fun CsvImportProgress.tally(row: CsvRow, conversion: CsvRowConversion, journalWritten: Boolean): CsvImportProgress {
    val produced = conversion.records.isNotEmpty() || conversion.journalEntry != null ||
        conversion.activity != null || conversion.food != null
    val rejectedRow = !produced && conversion.diagnostics.isNotEmpty()
    val empty = !produced && conversion.diagnostics.isEmpty()
    return copy(
        rowsRead = rowsRead + 1,
        rejected = rejected + conversion.diagnostics.size,
        journalDays = journalDays + if (conversion.journalEntry != null) 1 else 0,
        journalDaysUpdated = journalDaysUpdated + if (journalWritten) 1 else 0,
        rowsImported = rowsImported + if (produced) 1 else 0,
        rowsRejected = rowsRejected + if (rejectedRow) 1 else 0,
        emptyRows = emptyRows + if (empty) 1 else 0,
        bytesRead = row.bytesRead,
    )
}

/** Aborts the row flow once a terminal result is assembled. Flow collection has no `break`. */
private class StopCollectingException : Exception() {
    override fun fillInStackTrace(): Throwable = this
}

private val StopCollecting = StopCollectingException()
