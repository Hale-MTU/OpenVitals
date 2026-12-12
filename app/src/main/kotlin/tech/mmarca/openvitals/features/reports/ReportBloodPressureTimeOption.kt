package tech.mmarca.openvitals.features.reports

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.features.vitals.BloodPressureTimeFilterRow
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * Which blood pressure readings the report keeps: all day, morning and evening, morning or
 * evening, in the hours Settings, Vitals sets. Offered while blood pressure is ticked.
 */
@Composable
internal fun ReportBloodPressureTimeOption(
    state: ReportBuilderState,
    onSelect: (BloodPressureTimeFilter) -> Unit,
) {
    val formatter = remember { DateTimeFormatterProvider() }
    OpenVitalsCard(modifier = Modifier.fillMaxWidth().padding(top = Spacing.md)) {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg)) {
            Text(text = stringResource(R.string.metric_blood_pressure), style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(R.string.report_bp_time_filter_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Spacing.sm),
            )
            BloodPressureTimeFilterRow(
                selected = state.bloodPressureTimeFilter,
                windows = state.bloodPressureTimeWindows,
                dateTimeFormatterProvider = formatter,
                onSelect = onSelect,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
