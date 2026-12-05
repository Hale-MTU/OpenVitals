package tech.mmarca.openvitals.features.imports.applehealth

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayInputStream
import java.time.Instant
import java.util.Collections
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.data.repository.AppleHealthImportRepository
import tech.mmarca.openvitals.features.imports.IMPORT_QUOTA_PAUSE_BUDGET_MILLIS
import tech.mmarca.openvitals.features.imports.IMPORT_QUOTA_PAUSE_SLICE_MILLIS
import tech.mmarca.openvitals.features.imports.IMPORT_QUOTA_PAUSES_MILLIS

/**
 * The Apple Health import through a spent Health Connect write quota: a refused
 * batch pauses with a countdown and is written whole again; only a pause budget
 * with no accepted write stops the run, leaving the checkpoint resumable.
 * Every pause is recorded instead of slept.
 */
class AppleHealthImportQuotaWaitTest {

    /**
     * The picked export as the service reads it. [quotaRefusedCalls] refuses those
     * 1-based insert calls for quota; [quotaRefusedAfter] refuses every call after
     * that many, for ever. [failEveryBatch] refuses with a non-quota error;
     * [rejectRecordWhere] refuses a single record on its own.
     */
    private class QuotaExport(
        bytes: ByteArray,
        private val waitMillis: suspend (Long) -> Unit,
        quotaRefusedCalls: Set<Int> = emptySet(),
        quotaRefusedAfter: Int? = null,
        failEveryBatch: Boolean = false,
        rejectRecordWhere: ((Record) -> Boolean)? = null,
        /** The duplicate-check read refuses for quota, as a spent read quota would. */
        duplicateCheckQuota: Boolean = false,
    ) {
        val uri = mockk<Uri>()
        val repository = mockk<AppleHealthImportRepository>()
        val insertedBatches: MutableList<List<Record>> = Collections.synchronizedList(mutableListOf())
        /** The size of every insert call, batch or single, in order. */
        val insertCallSizes: MutableList<Int> = Collections.synchronizedList(mutableListOf())
        var batchCalls = 0
        val service: AppleHealthImportService

        init {
            val resolver = mockk<ContentResolver>()
            val context = mockk<Context>()
            every { context.contentResolver } returns resolver
            every { resolver.openInputStream(uri) } returns ByteArrayInputStream(bytes)
            every { repository.isMindfulnessAvailable() } returns true
            coEvery { repository.findMatchingImportedClientRecordIds(any(), any(), any(), any()) } coAnswers {
                if (duplicateCheckQuota) throw IllegalStateException("Quota has been exceeded")
                emptySet()
            }
            coEvery { repository.insertImportedRecords(any()) } coAnswers {
                val records = firstArg<List<Record>>()
                batchCalls++
                insertCallSizes += records.size
                if (batchCalls in quotaRefusedCalls || (quotaRefusedAfter != null && batchCalls > quotaRefusedAfter)) {
                    throw IllegalStateException("Quota has been exceeded")
                }
                if (records.size > 1 && failEveryBatch) throw IllegalStateException("batch refused")
                if (records.size == 1 && rejectRecordWhere?.invoke(records.single()) == true) {
                    throw IllegalStateException("record refused")
                }
                insertedBatches += records
            }
            service = AppleHealthImportService(context, repository, waitMillis)
        }
    }

    private val pauses = mutableListOf<Long>()

    private fun recorder(): suspend (Long) -> Unit = { millis -> pauses += millis }

    /** [count] heart-rate records, one per minute from 2026-01-01. */
    private fun heartRateExport(count: Int): String = buildString {
        appendLine("<HealthData>")
        repeat(count) { index ->
            val hour = (index / 60).toString().padStart(2, '0')
            val minute = (index % 60).toString().padStart(2, '0')
            appendLine(
                """<Record type="HKQuantityTypeIdentifierHeartRate" sourceName="Watch" """ +
                    """startDate="2026-01-01 $hour:$minute:00 +0000" """ +
                    """endDate="2026-01-01 $hour:$minute:00 +0000" unit="count/min" value="62" />""",
            )
        }
        appendLine("</HealthData>")
    }

    @Test
    fun `a quota-refused batch is written whole again after the pauses, and the tally lands in the report`() = runTest {
        // 1000 records: calls 2,3 refuse batch 2 (15 s + 30 s pauses), call 5 refuses batch 3
        // once (15 s again, because the accepted write of batch 2 reset the streak).
        val export = QuotaExport(
            heartRateExport(1000).toByteArray(),
            waitMillis = recorder(),
            quotaRefusedCalls = setOf(2, 3, 5),
        )
        val countdowns = Collections.synchronizedList(mutableListOf<Int>())
        val progresses = Collections.synchronizedList(mutableListOf<AppleHealthImportProgress>())

        val result = export.service.importAppleHealthExport(
            export.uri,
            progress = { progress ->
                synchronized(progresses) { progresses += progress }
                progress.resumingInSeconds?.let { countdowns += it }
            },
        )

        assertEquals(1000, result.importedRecords)
        assertEquals(0, result.duplicateSkippedRecords)
        // The refused batches were retried WHOLE: never a per-record retry — and each landed once.
        assertEquals(listOf(300, 300, 300, 300, 300, 300, 100), export.insertCallSizes)
        assertEquals(listOf(300, 300, 300, 100), export.insertedBatches.map { it.size })
        assertEquals(3, result.quotaPauses)
        assertEquals(15_000L + 30_000L + 15_000L, result.quotaWaitMillis)
        assertEquals(result.quotaWaitMillis, pauses.sum())
        assertTrue(result.shareableReportText.contains("Quota pauses: 3 (waited 1 min)"))
        // The countdown ran 15..1, then 30..1, then 15..1, and is cleared at the end.
        assertEquals(15, countdowns.first())
        assertEquals(1, countdowns[14])
        assertEquals(30, countdowns[15])
        assertEquals(1, countdowns.last())
        assertEquals(null, progresses.last().resumingInSeconds)
    }

    @Test
    fun `a quota that never refills stops the run after the pause budget, resumable from the checkpoint`() = runTest {
        // Call 1 lands; every later insert refuses for quota for ever.
        val export = QuotaExport(
            heartRateExport(700).toByteArray(),
            waitMillis = recorder(),
            quotaRefusedAfter = 1,
        )
        val checkpoints = mutableListOf<AppleHealthImportCheckpoint>()

        val error = try {
            export.service.importAppleHealthExport(
                export.uri,
                resumeCheckpoint = AppleHealthImportCheckpoint(
                    sourceKey = "same-export",
                    selectedCategories = setOf(AppleHealthImportCategory.HEART),
                    committedSelectedRecords = 0,
                    importedRecords = 0,
                    duplicateSkippedRecords = 0,
                    failedRecords = 0,
                    typeStats = emptyMap(),
                ),
                onCheckpoint = { checkpoints += it },
            )
            null
        } catch (quotaExhausted: AppleHealthImportQuotaExhaustedException) {
            quotaExhausted
        }

        assertNotNull(error)
        // The budget was spent, not the first refusal: 10 pauses, 2025 s total.
        assertTrue(pauses.sum() >= IMPORT_QUOTA_PAUSE_BUDGET_MILLIS)
        assertTrue(pauses.sum() < IMPORT_QUOTA_PAUSE_BUDGET_MILLIS + IMPORT_QUOTA_PAUSES_MILLIS.last())
        assertEquals(10, error!!.quotaPauses)
        assertTrue(error.message!!.contains("10 pause(s)"))
        // NO per-record retry: every insert call was a full 300-record batch.
        assertTrue(export.insertCallSizes.isNotEmpty())
        assertTrue(export.insertCallSizes.all { it == 300 })
        // The checkpoint stayed at the last committed batch, so a later run resumes there.
        assertEquals(listOf(300), checkpoints.map { it.committedSelectedRecords })
        assertEquals(listOf(300), export.insertedBatches.map { it.size })
    }

    @Test
    fun `cancelling during a quota pause stops within one slice and writes nothing after`() = runTest {
        val export = QuotaExport(
            heartRateExport(700).toByteArray(),
            waitMillis = recorder(),
            quotaRefusedAfter = 1,
        )
        var batchCallsAtCancel = -1
        // A supervisor parent and a handler keep the child's failure out of the test scope:
        // what matters here is that the run stops and writes nothing after the cancel.
        val supervisor = Job() + CoroutineExceptionHandler { _, _ -> }
        var job: Job? = null

        job = launch(supervisor) {
            export.service.importAppleHealthExport(
                export.uri,
                progress = { progress ->
                    if (progress.resumingInSeconds != null && progress.resumingInSeconds!! <= 12) {
                        batchCallsAtCancel = export.batchCalls
                        job?.cancel()
                    }
                },
            )
        }
        // The progress callback cancels the job from inside the pause; join waits that out.
        runCatching { job!!.join() }

        assertTrue(job!!.isCancelled)
        // The cancel landed during the fourth one-second slice of the first 15 s pause.
        assertEquals(4 * IMPORT_QUOTA_PAUSE_SLICE_MILLIS, pauses.sum())
        // No write attempt happened after the cancel.
        assertEquals(batchCallsAtCancel, export.batchCalls)
        assertEquals(listOf(300), export.insertedBatches.map { it.size })
    }

    @Test
    fun `a non-quota batch failure keeps the per-record retry and counts no pause`() = runTest {
        val export = QuotaExport(
            heartRateExport(5).toByteArray(),
            waitMillis = recorder(),
            failEveryBatch = true,
            rejectRecordWhere = { record ->
                record is androidx.health.connect.client.records.HeartRateRecord &&
                    record.startTime == Instant.parse("2026-01-01T00:02:00Z")
            },
        )

        val result = export.service.importAppleHealthExport(export.uri)

        assertEquals(4, result.importedRecords)
        assertEquals(1, result.failedRecords)
        // The batch was refused once, then each record was tried on its own.
        assertEquals(listOf(5, 1, 1, 1, 1, 1), export.insertCallSizes)
        assertEquals(0, result.quotaPauses)
        assertEquals(0L, result.quotaWaitMillis)
        assertTrue(pauses.isEmpty())
        assertTrue(result.diagnostics.any { it.reasonCode == "insert_failed" })
    }

    @Test
    fun `a resume with an active quota skips the committed records and pauses normally on the next batch`() = runTest {
        val selectedCategories = setOf(AppleHealthImportCategory.HEART)
        val export = QuotaExport(
            heartRateExport(700).toByteArray(),
            waitMillis = recorder(),
            quotaRefusedCalls = setOf(1, 2),
        )
        val checkpoints = mutableListOf<AppleHealthImportCheckpoint>()

        val result = export.service.importAppleHealthExport(
            export.uri,
            selectedCategories = selectedCategories,
            resumeCheckpoint = AppleHealthImportCheckpoint(
                sourceKey = "same-export",
                selectedCategories = selectedCategories,
                committedSelectedRecords = 300,
                importedRecords = 300,
                duplicateSkippedRecords = 0,
                failedRecords = 0,
                typeStats = emptyMap(),
            ),
            onCheckpoint = { checkpoints += it },
        )

        assertEquals(700, result.importedRecords)
        // The first 300-record batch was skipped by the checkpoint: no insert call for it.
        // Batch 2 was refused twice (15 s + 30 s) then written whole; batch 3 landed.
        assertEquals(listOf(300, 300, 300, 100), export.insertCallSizes)
        assertEquals(listOf(300, 100), export.insertedBatches.map { it.size })
        assertEquals(2, result.quotaPauses)
        assertEquals(IMPORT_QUOTA_PAUSES_MILLIS[0] + IMPORT_QUOTA_PAUSES_MILLIS[1], result.quotaWaitMillis)
        assertEquals(listOf(600, 700), checkpoints.map { it.committedSelectedRecords })
    }

    @Test
    fun `an empty export writes nothing and takes no pause`() = runTest {
        val export = QuotaExport("<HealthData></HealthData>".toByteArray(), waitMillis = recorder())

        val result = export.service.importAppleHealthExport(export.uri)

        assertEquals(0, result.importedRecords)
        assertTrue(export.insertCallSizes.isEmpty())
        assertEquals(0, result.quotaPauses)
        assertTrue(pauses.isEmpty())
    }

    @Test
    fun `a quota failure on the duplicate-check read does not block or pause the write`() = runTest {
        val export = QuotaExport(
            heartRateExport(700).toByteArray(),
            waitMillis = recorder(),
            duplicateCheckQuota = true,
        )

        val result = export.service.importAppleHealthExport(export.uri)

        // The lookup failed, so nothing was seen as present; every record was written anyway.
        assertEquals(700, result.importedRecords)
        assertEquals(0, result.duplicateSkippedRecords)
        assertEquals(700, export.insertedBatches.sumOf { it.size })
        // The read path never pauses: no pause was taken.
        assertEquals(0, result.quotaPauses)
        assertTrue(pauses.isEmpty())
        assertTrue(result.shareableReportText.contains("Existing clientRecordId lookup failed"))
    }

    @Test
    fun `a weight export refused for quota once then accepted imports every record once`() = runTest {
        val xml = buildString {
            appendLine("<HealthData>")
            repeat(10) { index ->
                appendLine(
                    """<Record type="HKQuantityTypeIdentifierBodyMass" sourceName="Scale" """ +
                        """startDate="2026-01-${(index + 1).toString().padStart(2, '0')} 09:00:00 +0000" """ +
                        """endDate="2026-01-${(index + 1).toString().padStart(2, '0')} 09:00:00 +0000" unit="kg" value="7${index % 10}.0" />""",
                )
            }
            appendLine("</HealthData>")
        }
        val export = QuotaExport(
            xml.toByteArray(),
            waitMillis = recorder(),
            quotaRefusedCalls = setOf(1),
        )

        val result = export.service.importAppleHealthExport(export.uri)

        assertEquals(10, result.importedRecords)
        assertTrue(export.insertedBatches.all { batch -> batch.all { it is WeightRecord } })
        assertEquals(1, result.quotaPauses)
        assertEquals(IMPORT_QUOTA_PAUSES_MILLIS[0], result.quotaWaitMillis)
        assertTrue(result.shareableReportText.contains("Quota pauses: 1 (waited 15 s)"))
    }
}
