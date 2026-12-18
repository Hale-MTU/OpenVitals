package tech.mmarca.openvitals.features.reports

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.repository.report.ReportCancellation
import tech.mmarca.openvitals.data.repository.report.ReportProgress
import tech.mmarca.openvitals.domain.model.NutritionNutrientGroup
import tech.mmarca.openvitals.domain.model.ReportGranularity
import tech.mmarca.openvitals.domain.model.ReportMetric
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows
import tech.mmarca.openvitals.domain.preferences.DailyTimeWindow
import tech.mmarca.openvitals.navigation.REPORT_ONLY_ARG
import tech.mmarca.openvitals.navigation.REPORT_ONLY_MEDICATIONS
import tech.mmarca.openvitals.util.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class ReportBuilderViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var service: ReportExportService

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>(), any()) } returns 0
        service = mockk()
        every { service.supportedMetrics() } returns ReportMetric.entries.toSet()
        every { service.metricTitle(any()) } answers { firstArg<ReportMetric>().name }
        every { service.requestablePermissionsFor(any()) } returns emptySet()
        every { service.medicalRecordsAvailable() } returns false
        coEvery { service.medicationsAvailable() } returns false
        every { service.bloodPressureTimeWindows() } returns BloodPressureTimeWindows.Default
        every { service.ecgAvailability } returns flowOf(false)
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    private fun viewModel() = ReportBuilderViewModel(service)

    /** As the medications screen opens it, to export the list. */
    private fun medicationListViewModel() = ReportBuilderViewModel(service, SavedStateHandle(mapOf(REPORT_ONLY_ARG to REPORT_ONLY_MEDICATIONS)))

    @Test fun `build cannot start with nothing selected`() = runTest {
        val viewModel = viewModel()

        assertFalse(viewModel.uiState.value.canBuild)
        viewModel.buildReport()
        advanceUntilIdle()

        assertEquals(ReportBuilderStep.CONFIGURE, viewModel.uiState.value.step)
        coVerify(exactly = 0) { service.build(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test fun `medical records alone make a report where the device offers them`() = runTest {
        every { service.medicalRecordsAvailable() } returns true
        coEvery { service.build(any(), any(), any(), any(), any(), any(), any()) } returns File("/tmp/openvitals-report-test.pdf")
        val viewModel = viewModel()

        viewModel.toggleMedical()
        assertTrue(viewModel.uiState.value.canBuild)
        viewModel.buildReport()
        advanceUntilIdle()

        coVerify(exactly = 1) {
            service.build(
                metrics = emptySet(),
                granularity = any(),
                start = any(),
                end = any(),
                onProgress = any(),
                cancellation = any(),
                includeMedicalRecords = true,
            )
        }
    }

    @Test fun `opened for the list of medications, the builder has them ticked and builds with nothing else`() = runTest {
        coEvery { service.medicationsAvailable() } returns true
        coEvery { service.build(any(), any(), any(), any(), any(), any(), any(), any()) } returns File("/tmp/openvitals-report-test.pdf")
        val viewModel = medicationListViewModel()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.canBuild)
        viewModel.buildReport()
        advanceUntilIdle()

        coVerify(exactly = 1) {
            service.build(
                metrics = emptySet(),
                granularity = any(),
                start = any(),
                end = any(),
                onProgress = any(),
                cancellation = any(),
                includeMedicalRecords = false,
                includeMedications = true,
            )
        }
    }

    @Test fun `medications are offered only where one is tracked, are ticked by hand, and select all leaves them out`() = runTest {
        val none = medicationListViewModel()
        advanceUntilIdle()
        assertFalse(none.uiState.value.medicationsAvailable)
        assertFalse(none.uiState.value.canBuild)

        coEvery { service.medicationsAvailable() } returns true
        val offered = viewModel()
        advanceUntilIdle()
        offered.selectAllMetrics()
        assertTrue(offered.uiState.value.medicationsAvailable)
        assertFalse(offered.uiState.value.includeMedications)
        offered.clearMetrics()
        offered.toggleMedications()
        assertTrue(offered.uiState.value.canBuild)
    }

    @Test fun `select all leaves medical records out, and a device without them never offers them`() = runTest {
        every { service.medicalRecordsAvailable() } returns true
        val offered = viewModel()
        offered.selectAllMetrics()
        assertFalse(offered.uiState.value.includeMedical)

        every { service.medicalRecordsAvailable() } returns false
        val notOffered = viewModel()
        notOffered.toggleMedical()
        assertFalse(notOffered.uiState.value.medicalAvailable)
        assertFalse(notOffered.uiState.value.canBuild)
    }

    @Test fun `select all leaves the nutrient breakdown out and keeps what was ticked there`() = runTest {
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.SODIUM)

        viewModel.selectAllMetrics()

        val selected = viewModel.uiState.value.selectedMetrics
        assertTrue(ReportMetric.STEPS in selected)
        assertTrue(ReportMetric.PROTEIN in selected)
        assertTrue(ReportMetric.SODIUM in selected)
        assertFalse(ReportMetric.VITAMIN_D in selected)
    }

    @Test fun `a breakdown heading ticks its whole group, then clears it`() = runTest {
        val minerals = ReportMetric.entries.filter { it.nutrient?.group == NutritionNutrientGroup.MINERALS }
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.SODIUM)

        viewModel.toggleMetrics(minerals)
        assertTrue(viewModel.uiState.value.selectedMetrics.containsAll(minerals))

        viewModel.toggleMetrics(minerals)
        assertTrue(viewModel.uiState.value.selectedMetrics.none { it in minerals })
    }

    @Test fun `a successful build lands on DONE with the staged file`() = runTest {
        val staged = File("/tmp/openvitals-report-test.pdf")
        coEvery { service.build(any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            arg<(ReportProgress) -> Unit>(4).invoke(ReportProgress(1, 2, ReportMetric.STEPS))
            staged
        }
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.STEPS)

        viewModel.buildReport()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(ReportBuilderStep.DONE, state.step)
        assertEquals(staged, state.stagedFile)
        assertEquals(1, state.progress?.completed)
        coVerify(exactly = 1) {
            service.build(
                metrics = setOf(ReportMetric.STEPS),
                granularity = ReportGranularity.DAILY,
                start = any(),
                end = any(),
                onProgress = any(),
                cancellation = any(),
            )
        }
    }

    @Test fun `blood pressure keeps all day unless the builder says otherwise, and the choice reaches the build`() = runTest {
        val early = BloodPressureTimeWindows(morning = DailyTimeWindow(LocalTime.of(5, 0), LocalTime.of(9, 0)))
        every { service.bloodPressureTimeWindows() } returns early
        coEvery { service.build(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns File("r.pdf")
        val viewModel = viewModel()
        assertEquals(BloodPressureTimeFilter.ALL_DAY, viewModel.uiState.value.bloodPressureTimeFilter)
        assertEquals(early, viewModel.uiState.value.bloodPressureTimeWindows)
        viewModel.toggleMetric(ReportMetric.BLOOD_PRESSURE)
        viewModel.buildReport()
        advanceUntilIdle()
        assertEquals(ReportBuilderStep.DONE, viewModel.uiState.value.step)

        viewModel.setBloodPressureTimeFilter(BloodPressureTimeFilter.MORNING)
        // A new choice is a new report: the finished one is dropped.
        assertEquals(ReportBuilderStep.CONFIGURE, viewModel.uiState.value.step)
        assertNull(viewModel.uiState.value.stagedFile)
        viewModel.buildReport()
        advanceUntilIdle()

        coVerify(exactly = 1) {
            service.build(
                metrics = setOf(ReportMetric.BLOOD_PRESSURE),
                granularity = any(),
                start = any(),
                end = any(),
                onProgress = any(),
                cancellation = any(),
                includeMedicalRecords = any(),
                includeMedications = any(),
                bloodPressureTimeFilter = BloodPressureTimeFilter.MORNING,
            )
        }
    }

    @Test fun `the preset lookback resolves to an inclusive day span ending today`() = runTest {
        val start = slot<LocalDate>()
        val end = slot<LocalDate>()
        coEvery {
            service.build(any(), any(), capture(start), capture(end), any(), any())
        } returns File("r.pdf")
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.STEPS)
        viewModel.setLookback(30)

        viewModel.buildReport()
        advanceUntilIdle()

        assertEquals(LocalDate.now(), end.captured)
        assertEquals(LocalDate.now().minusDays(29), start.captured)
    }

    @Test fun `a failed build returns to CONFIGURE with the error flag`() = runTest {
        coEvery { service.build(any(), any(), any(), any(), any(), any(), any()) } throws IllegalStateException("boom")
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.STEPS)

        viewModel.buildReport()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(ReportBuilderStep.CONFIGURE, state.step)
        assertTrue(state.error)
        assertNull(state.stagedFile)
    }

    @Test fun `cancel flips the cancellation flag the service was handed`() = runTest {
        var handed: ReportCancellation? = null
        coEvery { service.build(any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            val cancellation = arg<ReportCancellation>(5)
            handed = cancellation
            // A real build outlives the cancel tap; without this the fake finishes first.
            while (!cancellation.isCancelled) kotlinx.coroutines.delay(10)
            File("r.pdf")
        }
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.STEPS)
        viewModel.buildReport()
        viewModel.cancelBuild()
        advanceUntilIdle()

        assertTrue(handed!!.isCancelled)
    }

    @Test fun `any configuration change invalidates a finished report`() = runTest {
        coEvery { service.build(any(), any(), any(), any(), any(), any(), any()) } returns File("r.pdf")
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.STEPS)
        viewModel.buildReport()
        advanceUntilIdle()
        assertEquals(ReportBuilderStep.DONE, viewModel.uiState.value.step)

        viewModel.setGranularity(ReportGranularity.WEEKLY)

        val state = viewModel.uiState.value
        assertEquals(ReportBuilderStep.CONFIGURE, state.step)
        assertNull(state.stagedFile)
    }

    @Test fun `an invalid custom range blocks the build`() = runTest {
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.STEPS)
        viewModel.setLookback(null)
        viewModel.setCustomStart(LocalDate.of(2026, 6, 1))
        viewModel.setCustomEnd(LocalDate.of(2026, 6, 30))
        assertTrue(viewModel.uiState.value.canBuild)

        viewModel.setCustomStart(LocalDate.of(2026, 7, 15))

        assertFalse(viewModel.uiState.value.canBuild)
    }

    @Test fun `custom ranges are clamped to the two-year cache window`() = runTest {
        val viewModel = viewModel()
        viewModel.setLookback(null)
        viewModel.setCustomEnd(LocalDate.of(2026, 8, 1))

        viewModel.setCustomStart(LocalDate.of(2020, 1, 1))

        val state = viewModel.uiState.value
        assertEquals(LocalDate.of(2020, 1, 1), state.customStart)
        assertEquals(LocalDate.of(2020, 1, 1).plusDays(ReportMaxRangeDays - 1), state.customEnd)
    }

    @Test fun `missing permissions reflect the current selection`() = runTest {
        every { service.requestablePermissionsFor(setOf(ReportMetric.SLEEP)) } returns setOf("sleep.read")
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.SLEEP)

        viewModel.refreshMissingPermissions(granted = emptySet())
        assertEquals(setOf("sleep.read"), viewModel.uiState.value.missingPermissions)

        viewModel.refreshMissingPermissions(granted = setOf("sleep.read"))
        assertTrue(viewModel.uiState.value.missingPermissions.isEmpty())
    }

    @Test fun `new report clears the finished state`() = runTest {
        coEvery { service.build(any(), any(), any(), any(), any(), any(), any()) } returns File("r.pdf")
        val viewModel = viewModel()
        viewModel.toggleMetric(ReportMetric.STEPS)
        viewModel.buildReport()
        advanceUntilIdle()

        viewModel.newReport()

        val state = viewModel.uiState.value
        assertEquals(ReportBuilderStep.CONFIGURE, state.step)
        assertNull(state.stagedFile)
        // The selection survives; only the artifact is gone.
        assertEquals(setOf(ReportMetric.STEPS), state.selectedMetrics)
    }
}
