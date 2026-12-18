package tech.mmarca.openvitals.features.reports

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.data.repository.report.ReportCancellation
import tech.mmarca.openvitals.data.repository.report.ReportProgress
import tech.mmarca.openvitals.domain.model.ReportGranularity
import tech.mmarca.openvitals.domain.model.ReportMetric
import tech.mmarca.openvitals.domain.model.ReportSection
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows
import tech.mmarca.openvitals.navigation.REPORT_ONLY_ARG
import tech.mmarca.openvitals.navigation.REPORT_ONLY_MEDICATIONS

enum class ReportBuilderStep { CONFIGURE, BUILDING, DONE }

/** The preset lookback chips; `null` selection means a custom range. */
val ReportLookbackPresets = listOf(30, 90, 180, 365)

/** Keeps a custom range to two years: a report reads every day of it at once. */
const val ReportMaxRangeDays = 730L

data class ReportBuilderState(
    val step: ReportBuilderStep = ReportBuilderStep.CONFIGURE,
    val supportedMetrics: List<ReportMetric> = emptyList(),
    val selectedMetrics: Set<ReportMetric> = emptySet(),
    val granularity: ReportGranularity = ReportGranularity.DAILY,
    val lookbackDays: Int? = 90,
    val customStart: LocalDate = LocalDate.now().minusDays(89),
    val customEnd: LocalDate = LocalDate.now(),
    val missingPermissions: Set<String> = emptySet(),
    val progress: ReportProgress? = null,
    val progressMetricTitle: String? = null,
    val stagedFile: File? = null,
    val error: Boolean = false,
    /** The device offers medical records, so their section can be added. */
    val medicalAvailable: Boolean = false,
    val includeMedical: Boolean = false,
    /** A medication is tracked in the app, so their section can be added. */
    val medicationsAvailable: Boolean = false,
    val includeMedications: Boolean = false,
    /** Which blood pressure readings the section keeps; offered while blood pressure is ticked. Not remembered. */
    val bloodPressureTimeFilter: BloodPressureTimeFilter = BloodPressureTimeFilter.ALL_DAY,
    /** The hours Settings, Vitals sets, named beside that choice. */
    val bloodPressureTimeWindows: BloodPressureTimeWindows = BloodPressureTimeWindows.Default,
    /** OpenWatch lets this app read its watches' ECGs, so their section can be added. */
    val ecgAvailable: Boolean = false,
    val includeEcg: Boolean = false,
) {
    val customRangeValid: Boolean get() = !customStart.isAfter(customEnd)

    /** A medical section alone makes a report too, and so do the medications. */
    val canBuild: Boolean
        get() = (selectedMetrics.isNotEmpty() || (includeMedical && medicalAvailable) || (includeMedications && medicationsAvailable) || (includeEcg && ecgAvailable)) &&
            (lookbackDays != null || customRangeValid)

    val metricsBySection: Map<ReportSection, List<ReportMetric>>
        get() = supportedMetrics.groupBy { it.section }

    val rangeStart: LocalDate
        get() = lookbackDays?.let { LocalDate.now().minusDays(it - 1L) } ?: customStart

    val rangeEnd: LocalDate
        get() = if (lookbackDays != null) LocalDate.now() else customEnd
}

/**
 * The report builder: configure, build, share or save. Any configuration
 * change after a build invalidates the staged PDF.
 */
@HiltViewModel
class ReportBuilderViewModel @Inject constructor(
    private val exportService: ReportExportService,
    savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    /** Opened from the medications screen: the medications are ticked and nothing else, which makes their list. */
    private val medicationList = savedStateHandle.get<String>(REPORT_ONLY_ARG) == REPORT_ONLY_MEDICATIONS
    private val _uiState = MutableStateFlow(ReportBuilderState(includeMedications = medicationList))
    val uiState: StateFlow<ReportBuilderState> = _uiState.asStateFlow()

    private var cancellation: ReportCancellation? = null

    init {
        refreshSupportedMetrics()
        // A Room read, so it follows. Until it answers the section is not offered, and a tick set for it waits.
        viewModelScope.launch {
            val available = runCatching { exportService.medicationsAvailable() }.getOrElse { if (it is CancellationException) throw it else false }
            _uiState.update { it.copy(medicationsAvailable = available) }
        }
        // OpenWatch's grant can come or go while the builder is open, and the link connects after it opens.
        viewModelScope.launch {
            exportService.ecgAvailability.collect { available -> _uiState.update { it.copy(ecgAvailable = available) } }
        }
    }

    private fun refreshSupportedMetrics() {
        val supported = exportService.supportedMetrics()
            .sortedWith(compareBy({ it.section.ordinal }, { it.ordinal }))
        val medicalAvailable = exportService.medicalRecordsAvailable()
        _uiState.update { state ->
            state.copy(
                supportedMetrics = supported,
                selectedMetrics = state.selectedMetrics.intersect(supported.toSet()),
                medicalAvailable = medicalAvailable,
                includeMedical = state.includeMedical && medicalAvailable,
                bloodPressureTimeWindows = exportService.bloodPressureTimeWindows(),
            )
        }
    }

    fun metricTitle(metric: ReportMetric): String = exportService.metricTitle(metric)

    fun toggleMetric(metric: ReportMetric) = configure { state ->
        state.copy(
            selectedMetrics = if (metric in state.selectedMetrics) {
                state.selectedMetrics - metric
            } else {
                state.selectedMetrics + metric
            },
        )
    }

    /** A breakdown heading: ticks every metric under it, or clears them when all are ticked. */
    fun toggleMetrics(metrics: Collection<ReportMetric>) = configure { state ->
        state.copy(
            selectedMetrics = if (state.selectedMetrics.containsAll(metrics)) {
                state.selectedMetrics - metrics.toSet()
            } else {
                state.selectedMetrics + metrics
            },
        )
    }

    /** Kept apart from the metrics: "Select all" never adds medical records. */
    fun toggleMedical() = configure { it.copy(includeMedical = !it.includeMedical) }

    /** Kept apart from the metrics too: "Select all" never adds the medications. */
    fun toggleMedications() = configure { it.copy(includeMedications = !it.includeMedications) }

    /** Kept apart from the metrics as well. */
    fun toggleEcg() = configure { it.copy(includeEcg = !it.includeEcg) }

    /** Every metric but the nutrient breakdown, which stays as the user ticked it. */
    fun selectAllMetrics() = configure { state ->
        state.copy(selectedMetrics = state.selectedMetrics + state.supportedMetrics.filterNot { it.isNutrientBreakdown })
    }

    fun clearMetrics() = configure { it.copy(selectedMetrics = emptySet()) }

    fun setBloodPressureTimeFilter(filter: BloodPressureTimeFilter) = configure { it.copy(bloodPressureTimeFilter = filter) }

    fun setGranularity(granularity: ReportGranularity) = configure { it.copy(granularity = granularity) }

    fun setLookback(days: Int?) = configure { it.copy(lookbackDays = days) }

    fun setCustomStart(date: LocalDate) = configure { state ->
        val clampedEnd = if (state.customEnd.isAfter(date.plusDays(ReportMaxRangeDays - 1))) {
            date.plusDays(ReportMaxRangeDays - 1)
        } else {
            state.customEnd
        }
        state.copy(customStart = date, customEnd = clampedEnd)
    }

    fun setCustomEnd(date: LocalDate) = configure { state ->
        val clampedStart = if (state.customStart.isBefore(date.minusDays(ReportMaxRangeDays - 1))) {
            date.minusDays(ReportMaxRangeDays - 1)
        } else {
            state.customStart
        }
        state.copy(customEnd = date, customStart = clampedStart)
    }

    /** The permissions the current selection still needs — for the callout. */
    fun refreshMissingPermissions(granted: Set<String>) {
        _uiState.update { state ->
            state.copy(
                missingPermissions = exportService.requestablePermissionsFor(state.selectedMetrics) - granted,
            )
        }
    }

    fun missingPermissionsFor(selection: Set<ReportMetric>): Set<String> =
        exportService.requestablePermissionsFor(selection)

    fun buildReport() {
        val state = _uiState.value
        if (!state.canBuild || state.step == ReportBuilderStep.BUILDING) return

        val cancel = ReportCancellation()
        cancellation = cancel
        _uiState.update {
            it.copy(
                step = ReportBuilderStep.BUILDING,
                progress = null,
                progressMetricTitle = null,
                stagedFile = null,
                error = false,
            )
        }
        viewModelScope.launch {
            try {
                val file = exportService.build(
                    metrics = state.selectedMetrics,
                    granularity = state.granularity,
                    start = state.rangeStart,
                    end = state.rangeEnd,
                    onProgress = { progress ->
                        _uiState.update {
                            it.copy(
                                progress = progress,
                                progressMetricTitle = progress.currentMetric?.let(exportService::metricTitle),
                            )
                        }
                    },
                    cancellation = cancel,
                    includeMedicalRecords = state.includeMedical && state.medicalAvailable,
                    includeMedications = state.includeMedications && state.medicationsAvailable,
                    bloodPressureTimeFilter = state.bloodPressureTimeFilter,
                    includeEcg = state.includeEcg && state.ecgAvailable,
                )
                _uiState.update { it.copy(step = ReportBuilderStep.DONE, stagedFile = file) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Log.w(TAG, "Report build failed", error)
                _uiState.update { it.copy(step = ReportBuilderStep.CONFIGURE, error = true) }
            } finally {
                cancellation = null
            }
        }
    }

    fun cancelBuild() {
        cancellation?.cancel()
    }

    fun newReport() {
        _uiState.update {
            it.copy(
                step = ReportBuilderStep.CONFIGURE,
                progress = null,
                progressMetricTitle = null,
                stagedFile = null,
                error = false,
            )
        }
    }

    /** Every configuration change routes here so a stale staged PDF can never survive one. */
    private fun configure(transform: (ReportBuilderState) -> ReportBuilderState) {
        _uiState.update { state ->
            transform(state).copy(
                step = ReportBuilderStep.CONFIGURE,
                stagedFile = null,
                error = false,
            )
        }
    }

    private companion object {
        const val TAG = "ReportBuilderViewModel"
    }
}
