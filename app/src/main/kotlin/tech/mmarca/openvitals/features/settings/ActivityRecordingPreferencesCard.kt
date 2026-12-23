package tech.mmarca.openvitals.features.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.AutoIdleMode
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.OptionDropdown
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
internal fun ActivityRecordingPreferencesCard(
    preferences: ActivityRecordingPreferences,
    onChange: (ActivityRecordingPreferences) -> Unit,
    modifier: Modifier = Modifier,
    coMapsPermissionName: () -> String? = { null },
    onCoMapsPermissionResult: () -> Unit = {},
    voiceCheck: VoiceCheckState = VoiceCheckState.Idle,
    onCheckVoice: () -> Unit = {},
) {
    // CoMaps' own permission, named after the installed flavour. Requested when
    // the integration is switched on.
    val coMapsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { onCoMapsPermissionResult() }

    OpenVitalsCard(
        modifier = modifier.fillMaxWidth(),

    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_activity_recording_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.settings_activity_recording_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SettingsSwitchRow(
                title = stringResource(R.string.settings_activity_recording_keep_screen_on_title),
                body = stringResource(R.string.settings_activity_recording_keep_screen_on_body),
                checked = preferences.keepScreenOnDuringRecording,
                onCheckedChange = { enabled -> onChange(preferences.copy(keepScreenOnDuringRecording = enabled)) },
            )

            OptionDropdown(
                label = stringResource(R.string.settings_activity_recording_auto_idle_title),
                options = AutoIdleMode.entries,
                selected = preferences.autoIdleMode,
                optionText = { mode ->
                    stringResource(when (mode) {
                        AutoIdleMode.OFF -> R.string.settings_activity_recording_off
                        AutoIdleMode.MOVING_TIME -> R.string.activity_entry_recording_moving_time
                        AutoIdleMode.PAUSE_RECORDING -> R.string.settings_activity_recording_motion_pause_title
                    })
                },
                enabled = true,
                allowNone = false,
                onSelect = { mode -> mode?.let { onChange(preferences.copy(autoIdleMode = it)) } },
            )
            if (preferences.autoIdleEnabled) {
                Text(
                    text = stringResource(if (preferences.autoIdleMode == AutoIdleMode.PAUSE_RECORDING) {
                        R.string.settings_activity_recording_motion_pause_body
                    } else {
                        R.string.settings_activity_recording_auto_idle_body
                    }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ActivityRecordingSegmentedChoice(
                title = stringResource(R.string.settings_activity_recording_idle_timeout_title),
                options = listOf(5, 10, 30, 60),
                selected = preferences.autoIdleTimeoutSeconds,
                enabled = preferences.autoIdleEnabled,
                label = { seconds -> stringResource(R.string.settings_activity_recording_seconds, seconds) },
                onSelect = { seconds -> onChange(preferences.copy(autoIdleTimeoutSeconds = seconds)) },
            )

            if (preferences.autoIdleMode == AutoIdleMode.PAUSE_RECORDING) {
                ActivityRecordingNullableChoice(
                    title = stringResource(R.string.recording_long_stop_title),
                    options = ActivityRecordingPreferences.AllowedLongStopFinishMinutes,
                    selected = preferences.longStopFinishMinutes,
                    label = { minutes -> stringResource(R.string.activity_entry_recording_split_minutes, minutes) },
                    onSelect = { minutes -> onChange(preferences.copy(longStopFinishMinutes = minutes)) },
                )
                Text(
                    text = stringResource(R.string.recording_long_stop_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ActivityRecordingSegmentedChoice(
                title = stringResource(R.string.settings_activity_recording_accuracy_title),
                options = ActivityRecordingPreferences.AllowedGpsAccuracyMeters,
                selected = preferences.requiredGpsAccuracyMeters,
                label = { meters -> stringResource(R.string.settings_activity_recording_meters, meters) },
                onSelect = { meters -> onChange(preferences.copy(requiredGpsAccuracyMeters = meters)) },
            )

            ActivityRecordingRouteGapChoice(
                selected = preferences.routeGapMeters,
                onSelect = { meters -> onChange(preferences.copy(routeGapMeters = meters)) },
            )

            ActivityRecordingTimeIntervalChoice(
                selected = preferences.recordingTimeIntervalMillis,
                onSelect = { millis -> onChange(preferences.copy(recordingTimeIntervalMillis = millis)) },
            )

            ActivityRecordingDistanceIntervalChoice(
                selected = preferences.recordingDistanceIntervalMeters,
                onSelect = { meters -> onChange(preferences.copy(recordingDistanceIntervalMeters = meters)) },
            )

            SettingsSwitchRow(
                title = stringResource(R.string.settings_activity_recording_barometer_title),
                body = stringResource(R.string.settings_activity_recording_barometer_body),
                checked = preferences.barometerClimbEnabled,
                onCheckedChange = { enabled -> onChange(preferences.copy(barometerClimbEnabled = enabled)) },
            )

            SettingsSwitchRow(
                title = stringResource(R.string.settings_activity_recording_rest_bell_title),
                body = stringResource(R.string.settings_activity_recording_rest_bell_body),
                checked = preferences.restTimerBellEnabled,
                onCheckedChange = { enabled -> onChange(preferences.copy(restTimerBellEnabled = enabled)) },
            )

            SettingsSwitchRow(
                title = stringResource(R.string.settings_activity_recording_voice_title),
                body = stringResource(R.string.settings_activity_recording_voice_body),
                checked = preferences.voiceAnnouncementsEnabled,
                onCheckedChange = { enabled -> onChange(preferences.copy(voiceAnnouncementsEnabled = enabled)) },
            )

            ActivityRecordingNullableChoice(
                title = stringResource(R.string.settings_activity_recording_voice_time_title),
                options = ActivityRecordingPreferences.AllowedVoiceAnnouncementTimeIntervalMinutes,
                selected = preferences.voiceAnnouncementTimeIntervalMinutes,
                enabled = preferences.voiceAnnouncementsEnabled,
                label = { minutes -> stringResource(R.string.activity_entry_recording_split_minutes, minutes) },
                onSelect = { minutes -> onChange(preferences.copy(voiceAnnouncementTimeIntervalMinutes = minutes)) },
            )

            ActivityRecordingNullableChoice(
                title = stringResource(R.string.settings_activity_recording_voice_distance_title),
                options = ActivityRecordingPreferences.AllowedVoiceAnnouncementDistanceIntervalMeters,
                selected = preferences.voiceAnnouncementDistanceIntervalMeters,
                enabled = preferences.voiceAnnouncementsEnabled,
                label = { meters -> stringResource(R.string.settings_activity_recording_meters, meters) },
                onSelect = { meters -> onChange(preferences.copy(voiceAnnouncementDistanceIntervalMeters = meters)) },
            )

            SettingsSwitchRow(
                title = stringResource(R.string.settings_activity_recording_voice_idle_title),
                body = stringResource(R.string.settings_activity_recording_voice_idle_body),
                checked = preferences.voiceIdleAnnouncementsEnabled,
                onCheckedChange = { enabled -> onChange(preferences.copy(voiceIdleAnnouncementsEnabled = enabled)) },
                modifier = Modifier.padding(start = 8.dp),
            )

            SettingsSwitchRow(
                title = stringResource(R.string.settings_activity_recording_voice_lap_title),
                body = stringResource(R.string.settings_activity_recording_voice_lap_body),
                checked = preferences.voiceLapAnnouncementsEnabled,
                onCheckedChange = { enabled -> onChange(preferences.copy(voiceLapAnnouncementsEnabled = enabled)) },
                modifier = Modifier.padding(start = 8.dp),
            )

            VoiceCheckRow(state = voiceCheck, onCheck = onCheckVoice, modifier = Modifier.padding(start = Spacing.sm))

            SettingsSwitchRow(
                title = stringResource(R.string.settings_activity_recording_comaps_title),
                body = stringResource(R.string.settings_activity_recording_comaps_body),
                checked = preferences.coMapsNavigationContextEnabled,
                onCheckedChange = { enabled ->
                    onChange(preferences.copy(coMapsNavigationContextEnabled = enabled))
                    if (enabled) {
                        coMapsPermissionName()?.let(coMapsPermissionLauncher::launch)
                    }
                },
            )

            SettingsSwitchRow(
                title = stringResource(R.string.settings_activity_recording_comaps_save_title),
                body = stringResource(R.string.settings_activity_recording_comaps_save_body),
                checked = preferences.saveCoMapsNavigationContext,
                onCheckedChange = { enabled -> onChange(preferences.copy(saveCoMapsNavigationContext = enabled)) },
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun ActivityRecordingSegmentedChoice(
    title: String,
    options: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable (Int) -> String,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            options.forEachIndexed { index, value ->
                SegmentedButton(
                    selected = selected == value,
                    enabled = enabled,
                    onClick = { onSelect(value) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = options.size,
                    ),
                    label = { Text(label(value)) },
                )
            }
        }
    }
}

@Composable
private fun ActivityRecordingRouteGapChoice(
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf<Int?>(100, 200, 500, null)
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.settings_activity_recording_route_gap_title),
            style = MaterialTheme.typography.bodyMedium,
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            options.forEachIndexed { index, value ->
                SegmentedButton(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = options.size,
                    ),
                    label = {
                        Text(
                            if (value == null) {
                                stringResource(R.string.settings_activity_recording_off)
                            } else {
                                stringResource(R.string.settings_activity_recording_meters, value)
                            }
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun ActivityRecordingTimeIntervalChoice(
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    ActivityRecordingSegmentedChoice(
        title = stringResource(R.string.settings_activity_recording_time_interval_title),
        options = ActivityRecordingPreferences.AllowedRecordingTimeIntervalMillis,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        label = { millis ->
            if (millis == 500) {
                stringResource(R.string.settings_activity_recording_half_second)
            } else {
                stringResource(R.string.settings_activity_recording_seconds, millis / 1_000)
            }
        },
    )
}

@Composable
private fun ActivityRecordingDistanceIntervalChoice(
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    ActivityRecordingNullableChoice(
        title = stringResource(R.string.settings_activity_recording_distance_interval_title),
        options = ActivityRecordingPreferences.AllowedRecordingDistanceIntervalMeters,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        label = { meters -> stringResource(R.string.settings_activity_recording_meters, meters) },
        offLabel = stringResource(R.string.settings_activity_recording_auto),
    )
}

@Composable
private fun ActivityRecordingNullableChoice(
    title: String,
    options: List<Int>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    offLabel: String = stringResource(R.string.settings_activity_recording_off),
    label: @Composable (Int) -> String,
) {
    val allOptions = options.map<Int, Int?> { it } + null
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            allOptions.forEachIndexed { index, value ->
                SegmentedButton(
                    selected = selected == value,
                    enabled = enabled,
                    onClick = { onSelect(value) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = allOptions.size,
                    ),
                    label = {
                        Text(if (value == null) offLabel else label(value))
                    },
                )
            }
        }
    }
}
