package tech.mmarca.openvitals.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import java.time.LocalTime
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.labelRes
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeOfDay
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows
import tech.mmarca.openvitals.domain.preferences.DailyTimeWindow
import tech.mmarca.openvitals.features.manualentry.ManualEntryPickerButton
import tech.mmarca.openvitals.features.manualentry.ManualEntryTimePickerDialog
import tech.mmarca.openvitals.features.manualentry.localizedTimeText
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.theme.Spacing

/** One end of one window, the one the time picker is open for. */
private data class WindowEdge(val timeOfDay: BloodPressureTimeOfDay, val isStart: Boolean)

/** The hours that count as morning and as evening for blood pressure, each a From and an Until. */
@Composable
internal fun BloodPressureTimeWindowsCard(
    windows: BloodPressureTimeWindows,
    onChange: (BloodPressureTimeWindows) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf<WindowEdge?>(null) }
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.lg)) {
            Text(
                text = stringResource(R.string.settings_bp_windows_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.settings_bp_windows_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.xs),
            )
            BloodPressureTimeOfDay.entries.forEach { timeOfDay ->
                WindowRow(
                    timeOfDay = timeOfDay,
                    window = windows.window(timeOfDay),
                    onEdit = { isStart -> editing = WindowEdge(timeOfDay, isStart) },
                )
            }
        }
    }
    editing?.let { edge ->
        val window = windows.window(edge.timeOfDay)
        val title = "${stringResource(edge.timeOfDay.labelRes())} · " +
            stringResource(if (edge.isStart) R.string.bp_window_from else R.string.bp_window_until)
        ManualEntryTimePickerDialog(
            selectedTime = if (edge.isStart) window.start else window.end,
            title = title,
            onDismiss = { editing = null },
            onConfirm = { time ->
                editing = null
                onChange(windows.withEdge(edge, time))
            },
        )
    }
}

@Composable
private fun WindowRow(
    timeOfDay: BloodPressureTimeOfDay,
    window: DailyTimeWindow,
    onEdit: (isStart: Boolean) -> Unit,
) {
    Text(
        text = stringResource(timeOfDay.labelRes()),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.xs),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.fillMaxWidth()) {
        ManualEntryPickerButton(
            label = stringResource(R.string.bp_window_from),
            value = window.start.localizedTimeText(),
            icon = Icons.Outlined.Schedule,
            enabled = true,
            onClick = { onEdit(true) },
            modifier = Modifier.weight(1f),
        )
        ManualEntryPickerButton(
            label = stringResource(R.string.bp_window_until),
            value = window.end.localizedTimeText(),
            icon = Icons.Outlined.Schedule,
            enabled = true,
            onClick = { onEdit(false) },
            modifier = Modifier.weight(1f),
        )
    }
}

private fun BloodPressureTimeWindows.withEdge(edge: WindowEdge, time: LocalTime): BloodPressureTimeWindows {
    val window = window(edge.timeOfDay)
    val moved = if (edge.isStart) window.copy(start = time) else window.copy(end = time)
    return when (edge.timeOfDay) {
        BloodPressureTimeOfDay.MORNING -> copy(morning = moved)
        BloodPressureTimeOfDay.EVENING -> copy(evening = moved)
    }
}
