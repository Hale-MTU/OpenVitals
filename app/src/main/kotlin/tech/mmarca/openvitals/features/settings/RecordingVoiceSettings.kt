package tech.mmarca.openvitals.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import java.text.NumberFormat
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.RecordingPaceBounds
import tech.mmarca.openvitals.domain.preferences.RecordingVoiceField
import tech.mmarca.openvitals.domain.preferences.RecordingVoicePreferences
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecorderChoice
import tech.mmarca.openvitals.features.manualentry.activity.recording.labelRes
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
internal fun RecordingVoiceSettings(
    preferences: ActivityRecordingPreferences,
    distanceUnit: UnitSystem,
    onChange: (ActivityRecordingPreferences) -> Unit,
) {
    val voice = preferences.voice
    val enabled = preferences.voiceAnnouncementsEnabled && voice.systemOutputAllowed
    VoiceSwitch(
        stringResource(R.string.settings_activity_recording_voice_title), enabled,
        stringResource(R.string.settings_activity_recording_voice_body),
    ) { onChange(preferences.copy(voiceAnnouncementsEnabled = it, voice = voice.copy(systemOutputAllowed = it))) }
    if (!enabled) return

    ActivityRecordingNullableChoice(
        title = stringResource(R.string.settings_activity_recording_voice_time_title),
        options = ActivityRecordingPreferences.AllowedVoiceAnnouncementTimeIntervalMinutes,
        selected = preferences.voiceAnnouncementTimeIntervalMinutes,
        label = { stringResource(R.string.activity_entry_recording_split_minutes, it) },
        onSelect = { onChange(preferences.copy(voiceAnnouncementTimeIntervalMinutes = it)) },
    )
    ActivityRecordingNullableChoice(
        title = stringResource(R.string.settings_activity_recording_voice_distance_title),
        options = ActivityRecordingPreferences.AllowedVoiceAnnouncementDistanceIntervalMeters,
        selected = preferences.voiceAnnouncementDistanceIntervalMeters,
        label = { stringResource(R.string.settings_activity_recording_meters, it) },
        onSelect = { onChange(preferences.copy(voiceAnnouncementDistanceIntervalMeters = it)) },
    )
    VoiceSwitch(
        stringResource(R.string.settings_activity_recording_voice_idle_title), preferences.voiceIdleAnnouncementsEnabled,
        stringResource(R.string.settings_activity_recording_voice_idle_body),
    ) { onChange(preferences.copy(voiceIdleAnnouncementsEnabled = it)) }
    VoiceSwitch(
        stringResource(R.string.settings_activity_recording_voice_lap_title), preferences.voiceLapAnnouncementsEnabled,
        stringResource(R.string.settings_activity_recording_voice_lap_body),
    ) { onChange(preferences.copy(voiceLapAnnouncementsEnabled = it)) }
    val percent = NumberFormat.getPercentInstance(LocalConfiguration.current.locales[0])
    RecorderChoice(
        stringResource(R.string.recording_voice_rate), percent.format(voice.ratePercent / 100.0), RecordingVoicePreferences.Rates,
        { onChange(preferences.copy(voice = voice.copy(ratePercent = it))) },
    ) { percent.format(it / 100.0) }
    Column {
        Text(stringResource(R.string.recording_voice_fields), style = MaterialTheme.typography.titleSmall)
        RecordingVoiceField.entries.forEach { field ->
            VoiceSwitch(stringResource(field.labelRes), field in voice.fields) { checked ->
                val fields = if (checked) voice.fields + field else voice.fields - field
                onChange(preferences.copy(voice = voice.copy(fields = fields)))
            }
        }
    }
    FreeRunPaceSettings(voice.freeRunPace, distanceUnit) { onChange(preferences.copy(voice = voice.copy(freeRunPace = it))) }
}

@Composable
private fun VoiceSwitch(title: String, checked: Boolean, description: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = LayoutMetrics.minTouchTarget).toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = Spacing.md)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun FreeRunPaceSettings(current: RecordingPaceBounds?, distanceUnit: UnitSystem, save: (RecordingPaceBounds?) -> Unit) {
    val unit = current?.unit ?: distanceUnit
    var fast by rememberSaveable(current?.fastSeconds, unit) { mutableStateOf(current?.fastSeconds?.paceText().orEmpty()) }
    var slow by rememberSaveable(current?.slowSeconds, unit) { mutableStateOf(current?.slowSeconds?.paceText().orEmpty()) }
    val draft = RecordingPaceBounds.create(parsePaceSeconds(fast) ?: 0, parsePaceSeconds(slow) ?: 0, unit)
    Column {
        Text(stringResource(R.string.recording_voice_free_run), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(
                if (unit == UnitSystem.IMPERIAL) R.string.recording_voice_pace_mile else R.string.recording_voice_pace_km,
            ), style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            fast, { if (it.length <= 5) fast = it }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.recording_voice_fastest)) }, singleLine = true,
        )
        OutlinedTextField(
            slow, { if (it.length <= 5) slow = it }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.recording_voice_slowest)) }, singleLine = true,
            isError = fast.isNotBlank() && slow.isNotBlank() && draft == null,
        )
        Row {
            TextButton(onClick = { save(draft) }, enabled = draft != null && draft != current) {
                Text(stringResource(R.string.action_save))
            }
            if (current != null) TextButton(onClick = { save(null) }) { Text(stringResource(R.string.action_remove)) }
        }
    }
}

internal fun parsePaceSeconds(text: String): Int? {
    val parts = text.trim().split(':')
    if (parts.size != 2 || parts[0].length !in 1..2 || parts[1].length != 2) return null
    if (!parts.all { part -> part.all(Char::isDigit) }) return null
    val minutes = parts[0].toIntOrNull()?.takeIf { it in 0..30 } ?: return null
    val seconds = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return minutes * 60 + seconds
}

private fun Int.paceText(): String = "${this / 60}:${(this % 60).toString().padStart(2, '0')}"
