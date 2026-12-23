package tech.mmarca.openvitals.features.vitals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import kotlin.math.roundToInt
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.core.presentation.labelRes
import tech.mmarca.openvitals.domain.model.BloodPressureWindowAverage
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeOfDay
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows
import tech.mmarca.openvitals.domain.preferences.DailyTimeWindow
import tech.mmarca.openvitals.features.heart.metricModifier
import tech.mmarca.openvitals.ui.components.InsightStat
import tech.mmarca.openvitals.ui.components.InsightStatGrid
import tech.mmarca.openvitals.ui.components.SectionHeader
import tech.mmarca.openvitals.ui.theme.Spacing
import tech.mmarca.openvitals.ui.theme.VitalsColor

/** All day, morning and evening, morning or evening, with the hours each window covers below. */
@Composable
internal fun BloodPressureTimeFilterRow(
    selected: BloodPressureTimeFilter,
    windows: BloodPressureTimeWindows,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onSelect: (BloodPressureTimeFilter) -> Unit,
    modifier: Modifier = metricModifier(),
) {
    Column(modifier = modifier) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier.fillMaxWidth(),
        ) {
            BloodPressureTimeFilter.entries.forEach { filter ->
                FilterChip(
                    selected = selected == filter,
                    onClick = { onSelect(filter) },
                    label = { Text(stringResource(filter.labelRes())) },
                )
            }
        }
        Text(
            text = BloodPressureTimeOfDay.entries.map { timeOfDay ->
                "${stringResource(timeOfDay.labelRes())} " +
                    windows.window(timeOfDay).hoursText(dateTimeFormatterProvider)
            }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.xs),
        )
    }
}

/** Morning against evening over the period, whatever the filter, with the pulse where one was saved. */
@Composable
internal fun BloodPressureTimeOfDayCard(
    averages: List<BloodPressureWindowAverage>,
    unitFormatter: UnitFormatter,
) {
    if (averages.isEmpty()) return
    val bpm = stringResource(R.string.unit_bpm)
    Column(modifier = metricModifier()) {
        SectionHeader(stringResource(R.string.settings_bp_windows_title), insideGutter = true)
        InsightStatGrid(
            stats = averages.map { average ->
                val reading = unitFormatter.bloodPressure(
                    average.systolic.roundToInt(),
                    average.diastolic.roundToInt(),
                )
                val readings = pluralStringResource(R.plurals.summary_readings, average.readings, unitFormatter.count(average.readings))
                val pulse = average.pulseBpm?.let {
                    stringResource(R.string.bp_pulse_average, "${it.roundToInt()} $bpm")
                }
                InsightStat(
                    title = stringResource(average.window.labelRes()),
                    value = reading.value,
                    unit = reading.unit,
                    icon = average.window.icon(),
                    accentColor = VitalsColor,
                    caption = listOfNotNull(readings, pulse).joinToString(" · "),
                )
            },
        )
    }
}

@Composable
private fun DailyTimeWindow.hoursText(formatter: DateTimeFormatterProvider): String =
    stringResource(
        R.string.dashboard_time_range,
        formatter.shortTime().format(start),
        formatter.shortTime().format(end),
    )

private fun BloodPressureTimeFilter.icon() = when (this) {
    BloodPressureTimeFilter.MORNING -> Icons.Outlined.WbSunny
    BloodPressureTimeFilter.EVENING -> Icons.Outlined.NightsStay
    else -> Icons.Outlined.Schedule
}
