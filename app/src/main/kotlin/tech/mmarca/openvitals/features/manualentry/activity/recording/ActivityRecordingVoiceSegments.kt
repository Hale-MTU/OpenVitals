package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Duration
import java.time.Instant
import kotlin.math.roundToLong
import tech.mmarca.healthcalculations.insights.activityRecordingRouteDistanceMeters
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer

internal data class RecordingVoiceSegment(val start: Instant, val end: Instant) {
    fun overlaps(from: Instant, until: Instant): Boolean = from < end && until > start

    fun activeMillis(state: ActivityRecordingState): Long = Duration.between(start, end).toMillis() -
        state.pauseIntervals.sumOf {
            Duration.between(maxOf(start, it.startTime), minOf(end, it.endTime)).toMillis().coerceAtLeast(0L)
        }

    fun averageHeartRate(state: ActivityRecordingState, samples: BleRecordingSampleBuffer): Long? =
        samples.heartRateSamples.asSequence().filter { it.beatsPerMinute > 0 && containsActiveSample(state, it.time) }
            .map { it.beatsPerMinute }.average().takeIf(Double::isFinite)?.toLong()

    fun averagePower(state: ActivityRecordingState, samples: BleRecordingSampleBuffer): Double? =
        samples.powerSamples.asSequence().filter { it.watts.isFinite() && it.watts >= 0.0 && containsActiveSample(state, it.time) }
            .map { it.watts }.average().takeIf(Double::isFinite)

    private fun containsActiveSample(state: ActivityRecordingState, time: Instant): Boolean =
        time >= start && time < end && state.pauseIntervals.none { time >= it.startTime && time < it.endTime }
}

internal fun ActivityRecordingState.voiceManualLap(now: Instant, completed: Boolean): RecordingVoiceSegment? {
    if (recordingKind != ActivityRecordingKind.GPS_ROUTE) return null
    val workoutStart = startTime ?: return null
    val lastLap = manualLaps.lastOrNull()
    val start = if (completed) lastLap?.startTime ?: return null else lastLap?.endTime ?: workoutStart
    val end = if (completed) lastLap?.endTime ?: return null else now
    return RecordingVoiceSegment(start, end).takeIf { workoutStart <= start && start < end && end <= now }
}

internal fun ActivityRecordingState.voiceLapDistance(lap: RecordingVoiceSegment): Double? {
    if (gpsStatus != ActivityGpsStatus.FIX) return null
    // Pause breaks carry no route distance. Other breaks can hide part of the lap.
    val hasUnknownGap = routeBreakIndexes.any { index ->
        val before = points.getOrNull(index - 1)?.time ?: return@any false
        val after = points.getOrNull(index)?.time ?: return@any false
        lap.overlaps(before, after) && pauseIntervals.none { before <= it.startTime && it.endTime <= after }
    }
    if (hasUnknownGap) return null
    return activityRecordingRouteDistanceMeters(points, routeBreakIndexes, lap.start, lap.end)
        .takeIf { it.isFinite() && it > 0.0 }
}

internal fun ActivityRecordingState.voiceDistanceSplit(
    intervalMeters: Int,
    now: Instant,
    edgeMeters: (ExerciseRoutePoint, ExerciseRoutePoint) -> Double = ExerciseRoutePoint::recordingDistanceMetersTo,
): RecordingVoiceSegment? {
    if (recordingKind != ActivityRecordingKind.GPS_ROUTE || sensorDistanceMeters != null || intervalMeters <= 0 ||
        !distanceMeters.isFinite() || distanceMeters < intervalMeters || points.size < 2
    ) return null
    val workoutStart = startTime ?: return null
    val endDistance = (distanceMeters / intervalMeters).toLong() * intervalMeters.toDouble()
    val startDistance = endDistance - intervalMeters
    val breaks = routeBreakIndexes.toSet()
    var afterDistance = distanceMeters
    var end: Instant? = null
    // Walk only the newest split, using the same edge distances as the live GPS total.
    for (index in points.lastIndex downTo 1) {
        if (index in breaks) return null
        val after = points[index]
        val before = points[index - 1]
        if (before.time < workoutStart || before.time >= after.time || after.time > now) return null
        val meters = edgeMeters(before, after)
        if (!meters.isFinite() || meters < 0.0) return null
        val beforeDistance = afterDistance - meters
        if (meters > 0.0) {
            val nanos = Duration.between(before.time, after.time).toNanos()
            if (end == null && endDistance > beforeDistance + BoundaryEpsilonMeters) {
                val fraction = ((endDistance - beforeDistance) / meters).coerceIn(0.0, 1.0)
                end = before.time.plusNanos((nanos * fraction).roundToLong())
            }
            val splitEnd = end
            // An exact boundary belongs to its first crossing, not to the end of a stationary stretch.
            val startsLeg = index == 1 || index - 1 in breaks
            if (splitEnd != null && (startDistance > beforeDistance + BoundaryEpsilonMeters ||
                    startsLeg && startDistance >= beforeDistance - DistanceRoundingMeters)
            ) {
                val fraction = ((startDistance - beforeDistance) / meters).coerceIn(0.0, 1.0)
                val start = before.time.plusNanos((nanos * fraction).roundToLong())
                return RecordingVoiceSegment(start, splitEnd).takeIf { start < splitEnd &&
                    pauseIntervals.none { pause -> it.overlaps(pause.startTime, pause.endTime) }
                }
            }
        }
        afterDistance = beforeDistance
    }
    return null
}

private const val BoundaryEpsilonMeters = 0.000_001

// A recovered draft stores its GPS total as a Float.
private const val DistanceRoundingMeters = 0.01
