package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Duration
import java.time.Instant
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.RecordingVoiceField
import tech.mmarca.openvitals.features.manualentry.activity.supportsSetRepetitions
import tech.mmarca.openvitals.features.manualentry.activity.supportsStepCounting

internal enum class RecordingVoiceEvent { PROGRESS, DISTANCE, LAP, IDLE, RESUMED }

internal class ActivityRecordingAnnouncementTracker {
    private var timeBucket: Long? = null
    private var distanceBucket: Long? = null
    private var timeInterval: Int? = null
    private var distanceInterval: Int? = null
    private var lapCount: Int? = null
    private var wasIdle = false

    fun next(state: ActivityRecordingState, prefs: ActivityRecordingPreferences, now: Instant): RecordingVoiceEvent? {
        if (state.status != ActivityRecordingStatus.RECORDING) {
            lapCount = state.manualLaps.size
            wasIdle = false
            return null
        }
        val time = prefs.voiceAnnouncementTimeIntervalMinutes
        val meters = prefs.voiceAnnouncementDistanceIntervalMeters
        val timeNow = time?.let { state.voiceActiveDuration(now).toMillis() / (it * 60_000L) }
        val distanceNow = meters?.let { (state.liveDistanceMeters / it).toLong() }
        val laps = state.manualLaps.size
        val idle = state.isAutoIdle(now)
        // Consume simultaneous milestones once, even if speech is muted or busy.
        val event = when {
            prefs.voiceLapAnnouncementsEnabled && lapCount?.let { laps > it } == true -> RecordingVoiceEvent.LAP
            prefs.voiceIdleAnnouncementsEnabled && idle != wasIdle -> if (idle) RecordingVoiceEvent.IDLE else RecordingVoiceEvent.RESUMED
            distanceNow != null && meters == distanceInterval && distanceNow > (distanceBucket ?: distanceNow) -> RecordingVoiceEvent.DISTANCE
            timeNow != null && time == timeInterval && timeNow > (timeBucket ?: timeNow) -> RecordingVoiceEvent.PROGRESS
            else -> null
        }
        timeBucket = timeNow?.let { if (time == timeInterval) maxOf(it, timeBucket ?: it) else it }
        distanceBucket = distanceNow?.let { if (meters == distanceInterval) maxOf(it, distanceBucket ?: it) else it }
        timeInterval = time
        distanceInterval = meters
        lapCount = laps
        wasIdle = idle
        return event
    }

    fun reset() {
        timeBucket = null
        distanceBucket = null
        timeInterval = null
        distanceInterval = null
        lapCount = null
        wasIdle = false
    }
}

internal fun ActivityRecordingState.voiceActiveDuration(now: Instant): Duration =
    elapsedDuration(now).minusMillis(totalPausedMillis).minus(restDuration(now)).coerceAtLeast(Duration.ZERO)

internal val RecordingVoiceField.labelRes: Int get() = when (this) {
    RecordingVoiceField.ACTIVE_TIME -> R.string.recording_voice_active_time
    RecordingVoiceField.DISTANCE -> R.string.activity_entry_recording_distance
    RecordingVoiceField.AVERAGE_SPEED -> R.string.activity_entry_recording_average_moving_speed
    RecordingVoiceField.CURRENT_LAP -> R.string.recording_voice_current_lap
    RecordingVoiceField.CURRENT_PACE -> R.string.recording_voice_current_pace
    RecordingVoiceField.AVERAGE_PACE -> R.string.stat_average_moving_pace
    RecordingVoiceField.HEART_RATE -> R.string.activity_recording_live_heart_rate
    RecordingVoiceField.AVERAGE_HEART_RATE -> R.string.metric_average_heart_rate
    RecordingVoiceField.POWER -> R.string.activity_recording_live_power
    RecordingVoiceField.LAP_PACE -> R.string.recording_voice_lap_pace
    RecordingVoiceField.LAP_HEART_RATE -> R.string.recording_voice_lap_heart_rate
    RecordingVoiceField.LAP_POWER -> R.string.recording_voice_lap_power
    RecordingVoiceField.SPLIT_PACE -> R.string.recording_voice_split_pace
    RecordingVoiceField.SPLIT_HEART_RATE -> R.string.recording_voice_split_heart_rate
    RecordingVoiceField.SPLIT_POWER -> R.string.recording_voice_split_power
    RecordingVoiceField.STEPS -> R.string.activity_entry_steps_title
    RecordingVoiceField.REPETITIONS -> R.string.activity_entry_repetitions_title
    RecordingVoiceField.AVERAGE_REPETITION_RATE -> R.string.recording_voice_avg_repetition_rate
    RecordingVoiceField.INDOOR_CYCLING_CADENCE -> R.string.recording_voice_indoor_cycling_cadence
}

internal fun RecordingVoiceEvent.spokenText(
    state: ActivityRecordingState,
    prefs: ActivityRecordingPreferences,
    now: Instant,
    context: Context,
    units: UnitFormatter,
    samples: () -> BleRecordingSampleBuffer,
): String? {
    if (this == RecordingVoiceEvent.IDLE) return context.getString(R.string.activity_recording_voice_idle)
    if (this == RecordingVoiceEvent.RESUMED) return context.getString(R.string.activity_recording_voice_resumed)
    val buffer by lazy(samples)
    val lap = state.manualLaps.size
    val manualLap by lazy { state.voiceManualLap(now, completed = this == RecordingVoiceEvent.LAP) }
    val splitMeters = prefs.voiceAnnouncementDistanceIntervalMeters.takeIf { this == RecordingVoiceEvent.DISTANCE }
    val split by lazy { splitMeters?.let { state.voiceDistanceSplit(it, now) } }
    val parts = buildList {
        RecordingVoiceField.entries.filter { it in prefs.voice.fields }.forEach { field ->
            val value = when (field) {
                RecordingVoiceField.ACTIVE_TIME -> formatRecordingElapsed(state.voiceActiveDuration(now))
                RecordingVoiceField.DISTANCE -> state.voiceDistance()?.let { units.distance(it).text }
                RecordingVoiceField.AVERAGE_SPEED -> state.voiceDistance()?.let { meters ->
                    state.movingDuration(now).toMillis().takeIf { it > 0L }?.let { units.averageSpeed(meters, it).text }
                }
                RecordingVoiceField.CURRENT_LAP -> (lap + 1).takeIf {
                    state.recordingKind == ActivityRecordingKind.GPS_ROUTE && this@spokenText != RecordingVoiceEvent.LAP
                }?.let(units::count)
                RecordingVoiceField.CURRENT_PACE -> state.voiceRunningSpeed(now, buffer)?.let { units.averagePace(it, 1_000)?.text }
                RecordingVoiceField.AVERAGE_PACE -> state.liveDistanceMeters.takeIf { state.isVoiceRunning() }
                    ?.let { units.averagePace(it, state.movingDuration(now).toMillis())?.text }
                RecordingVoiceField.HEART_RATE -> state.voiceHeartRate(now, buffer)?.let { units.heartRate(it).text }
                RecordingVoiceField.AVERAGE_HEART_RATE -> state.voiceAverageHeartRate(now, buffer)?.let { units.heartRate(it).text }
                RecordingVoiceField.POWER -> state.voicePower(now, buffer)?.let { units.power(it).text }
                RecordingVoiceField.LAP_PACE -> manualLap?.takeIf { state.isVoiceRunning() }?.let { window ->
                    state.voiceLapDistance(window)?.let { units.averagePace(it, window.activeMillis(state))?.text }
                }
                RecordingVoiceField.LAP_HEART_RATE -> manualLap?.averageHeartRate(state, buffer)?.let { units.heartRate(it).text }
                RecordingVoiceField.LAP_POWER -> manualLap?.averagePower(state, buffer)?.let { units.power(it).text }
                RecordingVoiceField.SPLIT_PACE -> split?.takeIf { state.isVoiceRunning() }?.let {
                    units.averagePace(checkNotNull(splitMeters).toDouble(), it.activeMillis(state))?.text
                }
                RecordingVoiceField.SPLIT_HEART_RATE -> split?.averageHeartRate(state, buffer)?.let { units.heartRate(it).text }
                RecordingVoiceField.SPLIT_POWER -> split?.averagePower(state, buffer)?.let { units.power(it).text }
                RecordingVoiceField.STEPS -> state.voiceSteps()?.let(units::count)
                RecordingVoiceField.REPETITIONS -> state.voiceRepetitions()?.let(units::count)
                RecordingVoiceField.AVERAGE_REPETITION_RATE -> state.voiceAverageRepetitionRate(now)?.let { units.decimal(it, 1) }
                RecordingVoiceField.INDOOR_CYCLING_CADENCE -> state.voiceIndoorCadence(now, buffer)?.let { units.cadence(it.toDouble()).text }
            }
            if (value != null) add("${context.getString(field.labelRes)}: $value")
        }
    }
    val summary = parts.takeIf { it.isNotEmpty() }?.joinToString(". ")
    return if (this != RecordingVoiceEvent.LAP) summary
    else if (summary == null) context.getString(R.string.detail_lap, lap)
    else context.getString(R.string.activity_recording_voice_lap, lap, summary)
}

private fun ActivityRecordingState.voiceDistance(): Double? = liveDistanceMeters.takeIf { it.isFinite() && it > 0.0 }

internal fun ActivityRecordingState.voiceSteps(): Long? = repetitionCount.takeIf {
    it > 0L && resolvedActivityType()?.supportsStepCounting == true
}

internal fun ActivityRecordingState.voiceRepetitions(): Long? = repetitionCount.takeIf {
    it > 0L && recordingKind == ActivityRecordingKind.REPETITION && resolvedActivityType()?.supportsSetRepetitions == true
}

internal fun ActivityRecordingState.voiceAverageRepetitionRate(now: Instant): Double? {
    val reps = voiceRepetitions() ?: return null
    val millis = voiceActiveDuration(now).toMillis()
    return if (millis > 0L) reps * 60_000.0 / millis else null
}

internal fun ActivityRecordingState.voiceIndoorCadence(now: Instant, samples: BleRecordingSampleBuffer): Long? =
    currentCyclingCadenceRpm?.takeIf { recordingKind == ActivityRecordingKind.TIMED && it >= 0L &&
        isRecentVoiceSample(samples.cyclingCadenceSamples.lastOrNull()?.time, now)
    }

private fun ActivityRecordingState.isVoiceRunning() = exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING ||
    exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL

internal fun ActivityRecordingState.voiceRunningSpeed(now: Instant, samples: BleRecordingSampleBuffer): Double? {
    if (!isVoiceRunning()) return null
    val sensorSpeed = currentSensorSpeedMetersPerSecond?.takeIf {
        isRecentVoiceSample(samples.speedSamples.lastOrNull { it.isRunning }?.time, now)
    }
    val gpsSpeed = effectiveCurrentSpeedMetersPerSecond(now).takeIf {
        gpsStatus == ActivityGpsStatus.FIX && lastLocationTime == latestUiPoint?.time &&
            isRecentVoiceSample(points.lastOrNull()?.time, now)
    }
    return (sensorSpeed ?: gpsSpeed)?.takeIf { it.isFinite() && it > 0.0 }
}

internal fun ActivityRecordingState.voicePower(now: Instant, samples: BleRecordingSampleBuffer): Double? =
    currentPowerWatts?.takeIf { it.isFinite() && it >= 0.0 && isRecentVoiceSample(samples.powerSamples.lastOrNull()?.time, now) }

internal fun ActivityRecordingState.voiceHeartRate(now: Instant, samples: BleRecordingSampleBuffer): Long? =
    currentHeartRateBpm?.takeIf { it > 0 && isRecentVoiceSample(samples.heartRateSamples.lastOrNull()?.time, now) }

internal fun ActivityRecordingState.voiceAverageHeartRate(now: Instant, samples: BleRecordingSampleBuffer): Long? {
    val start = startTime ?: return null
    var count = 0
    var sum = 0.0
    for (sample in samples.heartRateSamples) {
        if (sample.beatsPerMinute > 0 && sample.time in start..now &&
            pauseIntervals.none { sample.time >= it.startTime && sample.time < it.endTime }
        ) {
            count++
            sum += sample.beatsPerMinute
        }
    }
    return if (count > 0) (sum / count).toLong() else null
}

private fun ActivityRecordingState.isRecentVoiceSample(at: Instant?, now: Instant): Boolean {
    val from = pauseIntervals.lastOrNull()?.endTime ?: startTime ?: return false
    return at != null && at in maxOf(from, now.minusSeconds(5))..now
}
