package tech.mmarca.openvitals.core.geo

import java.time.Instant
import java.time.temporal.ChronoUnit
import tech.mmarca.healthcalculations.insights.ActivityRecordingSplit
import tech.mmarca.healthcalculations.insights.ActivitySplits
import tech.mmarca.healthcalculations.insights.RouteElevation
import tech.mmarca.healthcalculations.insights.buildActivitySplits
import tech.mmarca.healthcalculations.insights.activityRecordingRouteDistanceMeters
import tech.mmarca.healthcalculations.insights.activityRecordingTimeSplits
import tech.mmarca.healthcalculations.insights.toContinuousRouteSegments
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.ExerciseSegment
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.healthcalculations.model.withRouteBackfilledMetrics
import tech.mmarca.healthcalculations.model.withRouteDistance

/** Health Connect stores one flat route. Its pause segments mark where the next leg must start anew. */
fun List<ExerciseRoutePoint>.pauseRouteBreakIndexes(pauses: List<ActivityPauseInterval>): List<Int> {
    if (size < 2 || pauses.isEmpty()) return emptyList()
    val pauseEnds = pauses.filter { it.startTime.isBefore(it.endTime) }.map { it.endTime }.sorted()
    var nextPause = 0
    return buildList {
        for (index in 1 until this@pauseRouteBreakIndexes.size) {
            while (pauseEnds.getOrNull(nextPause)?.let { !it.isAfter(this@pauseRouteBreakIndexes[index - 1].time) } == true) {
                nextPause++
            }
            val end = pauseEnds.getOrNull(nextPause) ?: break
            if (!end.isAfter(this@pauseRouteBreakIndexes[index].time)) add(index)
        }
    }
}

fun ExerciseData.recordedPauseIntervals(): List<ActivityPauseInterval> = segments.mapNotNull {
    if (it.segmentType == ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE && it.startTime.isBefore(it.endTime)) {
        ActivityPauseInterval(it.startTime, it.endTime)
    } else {
        null
    }
}

/** [orderedPoints] must be in recording order so the output indexes address the same list. */
fun ExerciseData.pauseRouteBreakIndexes(orderedPoints: List<ExerciseRoutePoint>): List<Int> =
    orderedPoints.pauseRouteBreakIndexes(recordedPauseIntervals())

/** The adjacent GPS samples on either side of a discontinuity, not a pause interval. */
data class RouteGap(val before: Instant, val after: Instant) {
    init { require(before < after) }
}

fun List<ExerciseRoutePoint>.routeGapBreakIndexes(gaps: List<RouteGap>): List<Int> {
    if (gaps.isEmpty()) return emptyList()
    val boundaries = gaps.toHashSet()
    // Health Connect can round a location's timestamp to milliseconds on readback.
    val storedBoundaries = gaps.mapTo(mutableSetOf()) { it.before.routeStorageTime() to it.after.routeStorageTime() }
    return (1 until size).filter { index ->
        val before = this[index - 1].time
        val after = this[index].time
        before < after && (RouteGap(before, after) in boundaries || (before to after) in storedBoundaries)
    }
}

fun Instant.routeStorageTime(): Instant = truncatedTo(ChronoUnit.MILLIS)

fun List<ExerciseRoutePoint>.routeGapsAt(breakIndexes: List<Int>): List<RouteGap> =
    breakIndexes.map { RouteGap(this[it - 1].time, this[it].time) }

fun ExerciseData.routeBreakIndexes(points: List<ExerciseRoutePoint>, routeGaps: List<RouteGap>): List<Int> =
    (pauseRouteBreakIndexes(points) + points.routeGapBreakIndexes(routeGaps)).distinct().sorted()

fun List<ExerciseRoutePoint>.routeElevationGainWithoutBridges(breakIndexes: List<Int>): Double =
    if (breakIndexes.isEmpty()) {
        RouteElevation.routeElevationGain(this)
    } else {
        toContinuousRouteSegments(breakIndexes).sumOf(RouteElevation::routeElevationGain)
    }

fun routeTimeSplitsWithoutElevationBridges(
    points: List<ExerciseRoutePoint>,
    breakIndexes: List<Int>,
    splitMillis: Long,
): List<ActivityRecordingSplit> {
    val splits = activityRecordingTimeSplits(points, breakIndexes, splitMillis)
    if (splits.isEmpty() || breakIndexes.isEmpty()) return splits
    val climbByIndex = mutableMapOf<Int, Double>()
    // Anchor buckets to the same first timestamp, without a connected edge or altitude filter state.
    val anchor = points.first().copy(altitudeMeters = null)
    points.toContinuousRouteSegments(breakIndexes).filter { it.size >= 2 }.forEach { leg ->
        val legSplits = if (leg.first().time == anchor.time) {
            activityRecordingTimeSplits(leg, emptyList(), splitMillis)
        } else {
            activityRecordingTimeSplits(listOf(anchor) + leg, listOf(1), splitMillis)
        }
        legSplits.forEach { split ->
            climbByIndex[split.index] = (climbByIndex[split.index] ?: 0.0) + split.climbMeters
        }
    }
    return splits.map { it.copy(climbMeters = climbByIndex[it.index] ?: 0.0) }
}

fun buildActivitySplitsWithoutPauseBridges(
    workout: ExerciseData,
    routePoints: List<ExerciseRoutePoint>,
    speedSamples: List<SpeedSample>,
    heartRateSamples: List<HeartRateSample>,
    splitDistanceMeters: Double,
    routeGaps: List<RouteGap> = emptyList(),
): ActivitySplits {
    // The shared calculator integrates adjacent points and speeds. With a gap, use its labeled
    // recorded-lap or estimated fallback instead of treating the missing leg as a measured split.
    val hasGap = workout.routeBreakIndexes(routePoints.sortedBy { it.time }, routeGaps).isNotEmpty()
    return buildActivitySplits(
        workout = workout,
        routePoints = if (hasGap) emptyList() else routePoints,
        speedSamples = if (hasGap) emptyList() else speedSamples,
        heartRateSamples = heartRateSamples,
        splitDistanceMeters = splitDistanceMeters,
    )
}

fun ExerciseData.withPauseAwareRouteMetrics(
    preferRouteDistance: Boolean = false,
    routeGaps: List<RouteGap> = emptyList(),
): ExerciseData {
    val points = route.takeIf { it.status == ExerciseRouteStatus.DATA && (routeGaps.isNotEmpty() ||
        segments.any { segment -> segment.segmentType == ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE })
    }?.points.orEmpty().sortedBy { it.time }
    val breaks = routeBreakIndexes(points, routeGaps)
    if (breaks.isEmpty()) return if (preferRouteDistance) withRouteDistance() else withRouteBackfilledMetrics()

    val distance = activityRecordingRouteDistanceMeters(points, breaks, points.first().time, points.last().time)
        .takeIf { it.isFinite() && it >= 1.0 }
    return if (preferRouteDistance) {
        copy(totalDistanceMeters = distance ?: totalDistanceMeters)
    } else {
        copy(
            totalDistanceMeters = totalDistanceMeters.takeIf { it != null && it.isFinite() && it > 0.0 } ?: distance,
            elevationGainedMeters = elevationGainedMeters.takeIf { it != null && it.isFinite() && it > 0.0 }
                ?: points.routeElevationGainWithoutBridges(breaks).takeIf { it >= 1.0 },
        )
    }
}
