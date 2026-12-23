package tech.mmarca.openvitals.data.repository

import android.content.SharedPreferences
import androidx.core.content.edit
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.AutoIdleMode

/** The recording settings in [PreferencesRepository]'s file. */
internal fun SharedPreferences.readActivityRecordingPreferences(): ActivityRecordingPreferences =
    ActivityRecordingPreferences(
        autoIdleMode = autoIdleMode(),
        autoIdleTimeoutSeconds = getInt(
            KEY_ACTIVITY_RECORDING_AUTO_IDLE_TIMEOUT_SECONDS,
            ActivityRecordingPreferences.DefaultAutoIdleTimeoutSeconds,
        ),
        longStopFinishMinutes = getInt(KEY_ACTIVITY_RECORDING_LONG_STOP_FINISH_MINUTES, RECORDING_INTERVAL_OFF)
            .takeIf { it != RECORDING_INTERVAL_OFF },
        keepScreenOnDuringRecording = getBoolean(
            KEY_ACTIVITY_RECORDING_KEEP_SCREEN_ON,
            ActivityRecordingPreferences.DefaultKeepScreenOnDuringRecording,
        ),
        requiredGpsAccuracyMeters = getInt(
            KEY_ACTIVITY_RECORDING_REQUIRED_GPS_ACCURACY_METERS,
            ActivityRecordingPreferences.DefaultRequiredGpsAccuracyMeters,
        ),
        routeGapMeters = getInt(
            KEY_ACTIVITY_RECORDING_ROUTE_GAP_METERS,
            ActivityRecordingPreferences.DefaultRouteGapMeters ?: ROUTE_GAP_OFF,
        ).takeIf { it != ROUTE_GAP_OFF },
        barometerClimbEnabled = getBoolean(
            KEY_ACTIVITY_RECORDING_BAROMETER_CLIMB_ENABLED,
            ActivityRecordingPreferences.DefaultBarometerClimbEnabled,
        ),
        recordingDistanceIntervalMeters = getInt(
            KEY_ACTIVITY_RECORDING_DISTANCE_INTERVAL_METERS,
            ActivityRecordingPreferences.DefaultRecordingDistanceIntervalMeters ?: RECORDING_INTERVAL_OFF,
        ).takeIf { it != RECORDING_INTERVAL_OFF },
        recordingTimeIntervalMillis = getInt(
            KEY_ACTIVITY_RECORDING_TIME_INTERVAL_MILLIS,
            ActivityRecordingPreferences.DefaultRecordingTimeIntervalMillis,
        ),
        voiceAnnouncementsEnabled = getBoolean(
            KEY_ACTIVITY_RECORDING_VOICE_ENABLED,
            ActivityRecordingPreferences.DefaultVoiceAnnouncementsEnabled,
        ),
        voiceAnnouncementTimeIntervalMinutes = getInt(
            KEY_ACTIVITY_RECORDING_VOICE_TIME_INTERVAL_MINUTES,
            ActivityRecordingPreferences.DefaultVoiceAnnouncementTimeIntervalMinutes ?: RECORDING_INTERVAL_OFF,
        ).takeIf { it != RECORDING_INTERVAL_OFF },
        voiceAnnouncementDistanceIntervalMeters = getInt(
            KEY_ACTIVITY_RECORDING_VOICE_DISTANCE_INTERVAL_METERS,
            ActivityRecordingPreferences.DefaultVoiceAnnouncementDistanceIntervalMeters ?: RECORDING_INTERVAL_OFF,
        ).takeIf { it != RECORDING_INTERVAL_OFF },
        voiceIdleAnnouncementsEnabled = getBoolean(
            KEY_ACTIVITY_RECORDING_VOICE_IDLE_ENABLED,
            ActivityRecordingPreferences.DefaultVoiceIdleAnnouncementsEnabled,
        ),
        voiceLapAnnouncementsEnabled = getBoolean(
            KEY_ACTIVITY_RECORDING_VOICE_LAP_ENABLED,
            ActivityRecordingPreferences.DefaultVoiceLapAnnouncementsEnabled,
        ),
        restTimerBellEnabled = getBoolean(
            KEY_ACTIVITY_RECORDING_REST_TIMER_BELL_ENABLED,
            ActivityRecordingPreferences.DefaultRestTimerBellEnabled,
        ),
        coMapsNavigationContextEnabled = getBoolean(
            KEY_ACTIVITY_RECORDING_COMAPS_ENABLED,
            ActivityRecordingPreferences.DefaultCoMapsNavigationContextEnabled,
        ),
        saveCoMapsNavigationContext = getBoolean(
            KEY_ACTIVITY_RECORDING_COMAPS_SAVE,
            ActivityRecordingPreferences.DefaultSaveCoMapsNavigationContext,
        ),
    ).normalized()

internal fun SharedPreferences.writeActivityRecordingPreferences(preferences: ActivityRecordingPreferences) {
    val normalized = preferences.normalized()
    edit {
        putString(KEY_ACTIVITY_RECORDING_AUTO_IDLE_MODE, normalized.autoIdleMode.name)
        remove(KEY_ACTIVITY_RECORDING_AUTO_IDLE_ENABLED)
        putInt(KEY_ACTIVITY_RECORDING_AUTO_IDLE_TIMEOUT_SECONDS, normalized.autoIdleTimeoutSeconds)
        putInt(KEY_ACTIVITY_RECORDING_LONG_STOP_FINISH_MINUTES, normalized.longStopFinishMinutes ?: RECORDING_INTERVAL_OFF)
        putBoolean(KEY_ACTIVITY_RECORDING_KEEP_SCREEN_ON, normalized.keepScreenOnDuringRecording)
        putInt(KEY_ACTIVITY_RECORDING_REQUIRED_GPS_ACCURACY_METERS, normalized.requiredGpsAccuracyMeters)
        putInt(KEY_ACTIVITY_RECORDING_ROUTE_GAP_METERS, normalized.routeGapMeters ?: ROUTE_GAP_OFF)
        putBoolean(KEY_ACTIVITY_RECORDING_BAROMETER_CLIMB_ENABLED, normalized.barometerClimbEnabled)
        putInt(
            KEY_ACTIVITY_RECORDING_DISTANCE_INTERVAL_METERS,
            normalized.recordingDistanceIntervalMeters ?: RECORDING_INTERVAL_OFF,
        )
        putInt(KEY_ACTIVITY_RECORDING_TIME_INTERVAL_MILLIS, normalized.recordingTimeIntervalMillis)
        putBoolean(KEY_ACTIVITY_RECORDING_VOICE_ENABLED, normalized.voiceAnnouncementsEnabled)
        putInt(
            KEY_ACTIVITY_RECORDING_VOICE_TIME_INTERVAL_MINUTES,
            normalized.voiceAnnouncementTimeIntervalMinutes ?: RECORDING_INTERVAL_OFF,
        )
        putInt(
            KEY_ACTIVITY_RECORDING_VOICE_DISTANCE_INTERVAL_METERS,
            normalized.voiceAnnouncementDistanceIntervalMeters ?: RECORDING_INTERVAL_OFF,
        )
        putBoolean(KEY_ACTIVITY_RECORDING_VOICE_IDLE_ENABLED, normalized.voiceIdleAnnouncementsEnabled)
        putBoolean(KEY_ACTIVITY_RECORDING_VOICE_LAP_ENABLED, normalized.voiceLapAnnouncementsEnabled)
        putBoolean(KEY_ACTIVITY_RECORDING_REST_TIMER_BELL_ENABLED, normalized.restTimerBellEnabled)
        putBoolean(KEY_ACTIVITY_RECORDING_COMAPS_ENABLED, normalized.coMapsNavigationContextEnabled)
        putBoolean(KEY_ACTIVITY_RECORDING_COMAPS_SAVE, normalized.saveCoMapsNavigationContext)
    }
}

/**
 * The mode wins over the old switch, which a restored backup can write back next to it. The
 * switch only ever counted moving time, so it maps to Moving time or Off, never to pauses, and
 * is migrated the first time it is read.
 */
private fun SharedPreferences.autoIdleMode(): AutoIdleMode {
    val saved = getString(KEY_ACTIVITY_RECORDING_AUTO_IDLE_MODE, null)
        ?.let { name -> AutoIdleMode.entries.firstOrNull { it.name == name } }
    if (!contains(KEY_ACTIVITY_RECORDING_AUTO_IDLE_ENABLED)) return saved ?: AutoIdleMode.MOVING_TIME
    val mode = saved ?: if (getBoolean(KEY_ACTIVITY_RECORDING_AUTO_IDLE_ENABLED, true)) {
        AutoIdleMode.MOVING_TIME
    } else {
        AutoIdleMode.OFF
    }
    edit {
        putString(KEY_ACTIVITY_RECORDING_AUTO_IDLE_MODE, mode.name)
        remove(KEY_ACTIVITY_RECORDING_AUTO_IDLE_ENABLED)
    }
    return mode
}

private const val KEY_ACTIVITY_RECORDING_AUTO_IDLE_MODE = "activity_recording_auto_idle_mode"
private const val KEY_ACTIVITY_RECORDING_AUTO_IDLE_ENABLED = "activity_recording_auto_idle_enabled"
private const val KEY_ACTIVITY_RECORDING_AUTO_IDLE_TIMEOUT_SECONDS = "activity_recording_auto_idle_timeout_seconds"
private const val KEY_ACTIVITY_RECORDING_LONG_STOP_FINISH_MINUTES = "activity_recording_long_stop_finish_minutes"
private const val KEY_ACTIVITY_RECORDING_KEEP_SCREEN_ON = "activity_recording_keep_screen_on"
private const val KEY_ACTIVITY_RECORDING_REQUIRED_GPS_ACCURACY_METERS = "activity_recording_required_gps_accuracy_meters"
private const val KEY_ACTIVITY_RECORDING_ROUTE_GAP_METERS = "activity_recording_route_gap_meters"
private const val KEY_ACTIVITY_RECORDING_BAROMETER_CLIMB_ENABLED = "activity_recording_barometer_climb_enabled"
private const val KEY_ACTIVITY_RECORDING_DISTANCE_INTERVAL_METERS = "activity_recording_distance_interval_meters"
private const val KEY_ACTIVITY_RECORDING_TIME_INTERVAL_MILLIS = "activity_recording_time_interval_millis"
private const val KEY_ACTIVITY_RECORDING_VOICE_ENABLED = "activity_recording_voice_enabled"
private const val KEY_ACTIVITY_RECORDING_VOICE_TIME_INTERVAL_MINUTES = "activity_recording_voice_time_interval_minutes"
private const val KEY_ACTIVITY_RECORDING_VOICE_DISTANCE_INTERVAL_METERS = "activity_recording_voice_distance_interval_meters"
private const val KEY_ACTIVITY_RECORDING_VOICE_IDLE_ENABLED = "activity_recording_voice_idle_enabled"
private const val KEY_ACTIVITY_RECORDING_VOICE_LAP_ENABLED = "activity_recording_voice_lap_enabled"
private const val KEY_ACTIVITY_RECORDING_COMAPS_ENABLED = "activity_recording_comaps_navigation_enabled"
private const val KEY_ACTIVITY_RECORDING_COMAPS_SAVE = "activity_recording_comaps_navigation_save"
private const val KEY_ACTIVITY_RECORDING_REST_TIMER_BELL_ENABLED = "activity_recording_rest_timer_bell_enabled"
private const val ROUTE_GAP_OFF = 0
private const val RECORDING_INTERVAL_OFF = 0
