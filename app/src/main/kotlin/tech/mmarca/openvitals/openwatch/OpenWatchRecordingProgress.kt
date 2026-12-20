package tech.mmarca.openvitals.openwatch

import java.time.Instant
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingProgress
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingState
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingStatus
import tech.mmarca.openvitals.features.manualentry.activity.recording.movingDuration

/**
 * Where [state]'s recording stands at [now], for OpenWatch to show on a band that displays a phone's
 * workout (OpenLink version 6): the moving time, the distance, the speeds, the ascent and descent
 * (the barometer's where the phone has one, as the recording keeps them), and the energy above rest
 * where the recording works it out (a calorie goal's live figure); none otherwise. Paused while the
 * recording is, running while it records or rests between sets.
 */
internal fun recordingProgress(sessionId: String, state: ActivityRecordingState, now: Instant): OpenLinkRecordingProgress {
    val moving = state.movingDuration(now).seconds
    val distance = state.distanceMeters.takeIf { it > 0 }
    return OpenLinkRecordingProgress(
        sessionId = sessionId,
        atMillis = now.toEpochMilli(),
        phase = if (state.status == ActivityRecordingStatus.PAUSED) OpenLinkRecordingPhase.PAUSED else OpenLinkRecordingPhase.RECORDING,
        elapsedSeconds = moving,
        distanceMetres = distance,
        speedMetresPerSecond = state.currentSpeedMetersPerSecond,
        averageSpeedMetresPerSecond = distance?.takeIf { moving > 0 }?.let { it / moving },
        maxSpeedMetresPerSecond = state.maxSpeedMetersPerSecond,
        activeKcal = state.goalKcal,
        ascentMetres = if (state.hasBarometerElevation) state.barometerElevationGainedMeters else state.elevationGainedMeters,
        descentMetres = if (state.hasBarometerElevation) state.barometerElevationLostMeters else state.elevationLostMeters,
    ).valid()
}
