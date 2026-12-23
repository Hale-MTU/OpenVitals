package tech.mmarca.openvitals.features.vitals

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.healthcalculations.model.DatePeriod
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.MetricDetailSectionContext
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.healthcalculations.model.VitalsMeasurementType
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.features.heart.BloodPressureContextCardContent
import tech.mmarca.openvitals.features.heart.BloodPressureStatisticsContent
import tech.mmarca.openvitals.features.heart.HeartEntryListContent
import tech.mmarca.openvitals.features.heart.HeartRawDataConfidenceContent
import tech.mmarca.openvitals.features.heart.HeartUiState
import tech.mmarca.openvitals.features.heart.metricModifier
import tech.mmarca.openvitals.features.heart.noHeartMetricData
import tech.mmarca.openvitals.features.heart.renderChartMetricSections
import tech.mmarca.openvitals.ui.components.MetricLineChart
import tech.mmarca.openvitals.ui.components.localizedPeriodTitle
import tech.mmarca.openvitals.ui.theme.VitalsColor
import kotlin.math.roundToInt

internal fun LazyListScope.bloodPressureContent(
    state: HeartUiState,
    period: DatePeriod,
    unitFormatter: UnitFormatter,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    sectionContext: MetricDetailSectionContext,
    onEditVitalsMeasurement: (VitalsMeasurementType, String) -> Unit,
    onDeleteVitalsMeasurement: (VitalsMeasurementType, String) -> Unit,
    onSelectTimeFilter: (BloodPressureTimeFilter) -> Unit = {},
) {
    val display = state.display.metric
    val shown = state.bloodPressureShown
    if (display.hasVitalsEntries) {
        item(key = "blood_pressure_time_filter") {
            BloodPressureTimeFilterRow(
                selected = state.bloodPressureTimeFilter,
                windows = state.bloodPressureTimeWindows,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                onSelect = onSelectTimeFilter,
            )
        }
    }
    if (display.hasVitalsEntries && shown.current.isEmpty()) {
        noHeartMetricData(
            titleRes = R.string.metric_blood_pressure,
            messageRes = R.string.bp_time_filter_empty,
            icon = Icons.Outlined.FavoriteBorder,
            accentColor = VitalsColor,
        )
    } else if (display.hasVitalsEntries) {
        val sortedBloodPressure = shown.current.sortedBy { it.time }
        renderChartMetricSections(
            sectionContext = sectionContext,
            selectedRange = state.selectedRange,
            period = period,
            selectedDate = null,
            periodChart = {
                MetricLineChart(
                    title = stringResource(R.string.metric_blood_pressure),
                    series = bloodPressureSeries(
                        entries = sortedBloodPressure,
                        selectedRange = state.selectedRange,
                        systolicLabel = stringResource(R.string.vitals_entry_systolic_label),
                        diastolicLabel = stringResource(R.string.vitals_entry_diastolic_label),
                    ),
                    selectedRange = state.selectedRange,
                    period = period,
                    accentColor = VitalsColor,
                    summaryText = "${localizedPeriodTitle(state.selectedRange, period)} · ${
                        pluralStringResource(R.plurals.summary_readings, shown.current.size, unitFormatter.count(shown.current.size))
                    }",
                    dateTimeFormatterProvider = dateTimeFormatterProvider,
                    modifier = metricModifier(),
                    valueFormatter = { "${it.roundToInt()} mmHg" },
                )
            },
            dataConfidence = {
                HeartRawDataConfidenceContent(
                    period = period,
                    entries = shown.current,
                    source = { it.source },
                    time = { it.time },
                    accentColor = VitalsColor,
                )
            },
            contextInsight = {
                BloodPressureContextCardContent(
                    entry = shown.current.maxByOrNull { it.time },
                    guideline = state.bloodPressureGuideline,
                )
            },
            statistics = {
                Column {
                    BloodPressureStatisticsContent(
                        entries = shown.current,
                        previousEntries = shown.previous,
                        baselineEntries = shown.baseline,
                        period = period,
                        selectedRange = state.selectedRange,
                        unitFormatter = unitFormatter,
                    )
                    BloodPressureTimeOfDayCard(averages = shown.windowAverages, unitFormatter = unitFormatter)
                }
            },
            entries = {
                val bpmUnit = stringResource(R.string.unit_bpm)
                HeartEntryListContent(
                    entries = shown.current,
                    value = { entry ->
                        val reading = unitFormatter.bloodPressure(entry.systolicMmHg, entry.diastolicMmHg).text
                        entry.pulseBpm?.let { pulse -> "$reading · $pulse $bpmUnit" } ?: reading
                    },
                    source = { it.source },
                    time = { it.time },
                    dateTimeFormatterProvider = dateTimeFormatterProvider,
                    editable = { it.isOwnEntry && it.id.isNotBlank() },
                    onEdit = { onEditVitalsMeasurement(VitalsMeasurementType.BLOOD_PRESSURE, it.id) },
                    onDelete = { onDeleteVitalsMeasurement(VitalsMeasurementType.BLOOD_PRESSURE, it.id) },
                )
            },
        )
    } else if (!state.isLoading) {
        noHeartMetricData(
            titleRes = R.string.metric_blood_pressure,
            messageRes = R.string.message_no_blood_pressure,
            icon = Icons.Outlined.FavoriteBorder,
            accentColor = VitalsColor,
        )
    }
}
