package tech.mmarca.openvitals.features.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingStartMode
import tech.mmarca.openvitals.features.manualentry.activity.recording.startModeLabel
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton

@Composable
internal fun ActivityRecordingControlSettings(
    preferences: ActivityRecordingPreferences,
    onChange: (ActivityRecordingPreferences) -> Unit,
) {
    RecordingStartModeSetting(preferences.gpsStartMode) { onChange(preferences.copy(gpsStartMode = it)) }
    Text(
        stringResource(R.string.recording_inactivity_body),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ActivityRecordingNullableChoice(
        title = stringResource(R.string.recording_inactivity_setting),
        options = ActivityRecordingPreferences.AllowedInactivityFinishMinutes,
        selected = preferences.inactivityFinishMinutes,
        label = { stringResource(R.string.activity_entry_recording_split_minutes, it) },
        onSelect = { onChange(preferences.copy(inactivityFinishMinutes = it)) },
    )
    SettingsSwitchRow(
        title = stringResource(R.string.recording_control_setting),
        body = stringResource(R.string.recording_control_setting_body),
        checked = preferences.localControlEnabled,
        onCheckedChange = { onChange(preferences.copy(localControlEnabled = it)) },
    )
    SettingsSwitchRow(
        title = stringResource(R.string.recording_lock_status_setting),
        body = stringResource(R.string.recording_lock_status_body),
        checked = preferences.lockScreenStatusEnabled,
        onCheckedChange = { onChange(preferences.copy(lockScreenStatusEnabled = it)) },
    )
}

@Composable
private fun RecordingStartModeSetting(
    mode: ActivityRecordingStartMode,
    onChange: (ActivityRecordingStartMode) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var editingCountdown by rememberSaveable { mutableStateOf(false) }
    Text(stringResource(R.string.recording_start_setting), style = MaterialTheme.typography.bodyMedium)
    Box {
        OpenVitalsOutlinedButton(onClick = { expanded = true }) { Text(mode.startModeLabel()) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.recording_start_custom_countdown)) },
                onClick = { expanded = false; editingCountdown = true },
            )
            listOf(ActivityRecordingStartMode.Manual, ActivityRecordingStartMode.GpsReady, ActivityRecordingStartMode.Movement)
                .forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.startModeLabel()) },
                        onClick = { expanded = false; onChange(option) },
                    )
                }
        }
    }
    if (editingCountdown) {
        val current = (mode as? ActivityRecordingStartMode.Countdown)?.seconds ?: ActivityRecordingStartMode.Countdown.DefaultSeconds
        RecordingCountdownDialog(current, onDismiss = { editingCountdown = false }) {
            editingCountdown = false
            onChange(ActivityRecordingStartMode.Countdown(it))
        }
    }
}

@Composable
private fun RecordingCountdownDialog(current: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var input by rememberSaveable(current) { mutableStateOf(current.toString()) }
    val range = ActivityRecordingStartMode.Countdown.Seconds
    val seconds = input.takeIf { it.all(Char::isDigit) }?.toIntOrNull()?.takeIf { it in range }
    val guidance = stringResource(R.string.recording_start_countdown_range, range.first, range.last)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.recording_start_custom_countdown)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = if (seconds == null) Modifier.semantics { error(guidance) } else Modifier,
                label = { Text(stringResource(R.string.recording_start_countdown_seconds)) },
                supportingText = { Text(guidance) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                isError = seconds == null,
            )
        },
        confirmButton = {
            OpenVitalsTextButton(onClick = { seconds?.let(onSave) }, enabled = seconds != null) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { OpenVitalsTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
