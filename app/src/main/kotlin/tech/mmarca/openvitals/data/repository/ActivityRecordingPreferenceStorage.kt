package tech.mmarca.openvitals.data.repository

import android.content.SharedPreferences
import androidx.core.content.edit
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingStartMode
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_AUTO_IDLE_ENABLED
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_AUTO_IDLE_TIMEOUT_SECONDS
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_BAROMETER_CLIMB_ENABLED
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_DISTANCE_INTERVAL_METERS
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_KEEP_SCREEN_ON
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_MOTION_PAUSE_ENABLED
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_REQUIRED_GPS_ACCURACY_METERS
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_REST_TIMER_BELL_ENABLED
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_ROUTE_GAP_METERS
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_TIME_INTERVAL_MILLIS
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_VOICE_DISTANCE_INTERVAL_METERS
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_VOICE_ENABLED
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_VOICE_IDLE_ENABLED
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_VOICE_LAP_ENABLED
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_ACTIVITY_RECORDING_VOICE_TIME_INTERVAL_MINUTES
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_RECORDING_GPS_START_MODE
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.KEY_RECORDING_INACTIVITY_FINISH_MINUTES
import tech.mmarca.openvitals.data.repository.PreferencesRepository.Companion.RECORDING_INTERVAL_OFF

internal fun SharedPreferences.readActivityRecordingPreferences(): ActivityRecordingPreferences =
    ActivityRecordingPreferences(
        motionPauseEnabled = getBoolean(KEY_ACTIVITY_RECORDING_MOTION_PAUSE_ENABLED, false),
        gpsStartMode = getString(KEY_RECORDING_GPS_START_MODE, null)?.let(::decodeRecordingStartMode)
            ?: ActivityRecordingStartMode.Manual,
        inactivityFinishMinutes = readRecordingInterval(KEY_RECORDING_INACTIVITY_FINISH_MINUTES, null),
        localControlEnabled = getBoolean(KEY_RECORDING_LOCAL_CONTROL, false),
        lockScreenStatusEnabled = getBoolean(KEY_RECORDING_LOCK_SCREEN_STATUS, false),
        autoIdleEnabled = getBoolean(
            KEY_ACTIVITY_RECORDING_AUTO_IDLE_ENABLED,
            ActivityRecordingPreferences.DefaultAutoIdleEnabled,
        ),
        autoIdleTimeoutSeconds = getInt(
            KEY_ACTIVITY_RECORDING_AUTO_IDLE_TIMEOUT_SECONDS,
            ActivityRecordingPreferences.DefaultAutoIdleTimeoutSeconds,
        ),
        keepScreenOnDuringRecording = getBoolean(
            KEY_ACTIVITY_RECORDING_KEEP_SCREEN_ON,
            ActivityRecordingPreferences.DefaultKeepScreenOnDuringRecording,
        ),
        requiredGpsAccuracyMeters = getInt(
            KEY_ACTIVITY_RECORDING_REQUIRED_GPS_ACCURACY_METERS,
            ActivityRecordingPreferences.DefaultRequiredGpsAccuracyMeters,
        ),
        routeGapMeters = readRecordingInterval(
            KEY_ACTIVITY_RECORDING_ROUTE_GAP_METERS, ActivityRecordingPreferences.DefaultRouteGapMeters,
        ),
        barometerClimbEnabled = getBoolean(
            KEY_ACTIVITY_RECORDING_BAROMETER_CLIMB_ENABLED,
            ActivityRecordingPreferences.DefaultBarometerClimbEnabled,
        ),
        recordingDistanceIntervalMeters = readRecordingInterval(
            KEY_ACTIVITY_RECORDING_DISTANCE_INTERVAL_METERS, ActivityRecordingPreferences.DefaultRecordingDistanceIntervalMeters,
        ),
        recordingTimeIntervalMillis = getInt(
            KEY_ACTIVITY_RECORDING_TIME_INTERVAL_MILLIS,
            ActivityRecordingPreferences.DefaultRecordingTimeIntervalMillis,
        ),
        voiceAnnouncementsEnabled = getBoolean(
            KEY_ACTIVITY_RECORDING_VOICE_ENABLED,
            ActivityRecordingPreferences.DefaultVoiceAnnouncementsEnabled,
        ),
        voiceAnnouncementTimeIntervalMinutes = readRecordingInterval(
            KEY_ACTIVITY_RECORDING_VOICE_TIME_INTERVAL_MINUTES, ActivityRecordingPreferences.DefaultVoiceAnnouncementTimeIntervalMinutes,
        ),
        voiceAnnouncementDistanceIntervalMeters = readRecordingInterval(
            KEY_ACTIVITY_RECORDING_VOICE_DISTANCE_INTERVAL_METERS, ActivityRecordingPreferences.DefaultVoiceAnnouncementDistanceIntervalMeters,
        ),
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

private fun SharedPreferences.readRecordingInterval(key: String, default: Int?): Int? =
    getInt(key, default ?: RECORDING_INTERVAL_OFF).takeIf { it != RECORDING_INTERVAL_OFF }

internal fun SharedPreferences.writeActivityRecordingPreferences(preferences: ActivityRecordingPreferences) {
    val normalized = preferences.normalized()
    edit {
        putBoolean(KEY_ACTIVITY_RECORDING_MOTION_PAUSE_ENABLED, normalized.motionPauseEnabled)
        putString(KEY_RECORDING_GPS_START_MODE, normalized.gpsStartMode.preferenceValue())
        putInt(KEY_RECORDING_INACTIVITY_FINISH_MINUTES, normalized.inactivityFinishMinutes ?: RECORDING_INTERVAL_OFF)
        putBoolean(KEY_RECORDING_LOCAL_CONTROL, normalized.localControlEnabled)
        putBoolean(KEY_RECORDING_LOCK_SCREEN_STATUS, normalized.lockScreenStatusEnabled)
        putBoolean(KEY_ACTIVITY_RECORDING_AUTO_IDLE_ENABLED, normalized.autoIdleEnabled)
        putInt(KEY_ACTIVITY_RECORDING_AUTO_IDLE_TIMEOUT_SECONDS, normalized.autoIdleTimeoutSeconds)
        putBoolean(KEY_ACTIVITY_RECORDING_KEEP_SCREEN_ON, normalized.keepScreenOnDuringRecording)
        putInt(KEY_ACTIVITY_RECORDING_REQUIRED_GPS_ACCURACY_METERS, normalized.requiredGpsAccuracyMeters)
        putInt(KEY_ACTIVITY_RECORDING_ROUTE_GAP_METERS, normalized.routeGapMeters ?: RECORDING_INTERVAL_OFF)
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

// Keep the legacy spelling, including COUNTDOWN_5, COUNTDOWN_10 and COUNTDOWN_30.
internal fun ActivityRecordingStartMode.preferenceValue(): String = when (this) {
    ActivityRecordingStartMode.Manual -> "MANUAL"
    ActivityRecordingStartMode.GpsReady -> "GPS_READY"
    ActivityRecordingStartMode.Movement -> "MOVEMENT"
    is ActivityRecordingStartMode.Countdown -> "COUNTDOWN_$seconds"
}

internal fun decodeRecordingStartMode(value: String): ActivityRecordingStartMode? = when (value) {
    "MANUAL" -> ActivityRecordingStartMode.Manual
    "GPS_READY" -> ActivityRecordingStartMode.GpsReady
    "MOVEMENT" -> ActivityRecordingStartMode.Movement
    else -> value.removePrefix("COUNTDOWN_").toIntOrNull()
        ?.takeIf { it in ActivityRecordingStartMode.Countdown.Seconds }
        ?.let { ActivityRecordingStartMode.Countdown(it) }
        ?.takeIf { it.preferenceValue() == value }
}

internal const val KEY_RECORDING_LOCAL_CONTROL = "recording_local_control"
internal const val KEY_RECORDING_LOCK_SCREEN_STATUS = "recording_lock_screen_status"
private const val KEY_ACTIVITY_RECORDING_COMAPS_ENABLED = "activity_recording_comaps_navigation_enabled"
private const val KEY_ACTIVITY_RECORDING_COMAPS_SAVE = "activity_recording_comaps_navigation_save"
