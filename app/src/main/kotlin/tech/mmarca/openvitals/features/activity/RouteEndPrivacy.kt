package tech.mmarca.openvitals.features.activity

import java.time.Duration
import java.time.Instant
import kotlin.math.cos
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.healthcalculations.insights.toContinuousRouteSegments
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.openvitals.core.geo.RouteProgress

/** How far around its start and its end an exported route has no points. */
internal const val HiddenRouteEndMeters = 300

/** The part of a workout away from its route's ends, and where in its points a hidden stretch was cut out. */
internal class WorkoutWithoutRouteEnds(val workout: ExerciseData, val breakIndexes: List<Int>) {
    /**
     * [series] without the samples of a hidden stretch in the middle: the speeds there add up to the
     * way to the door. Those before the first point and after the last are outside [workout].
     */
    fun visible(series: ActivityWorkoutSeries): ActivityWorkoutSeries {
        val points = workout.route.points
        val hidden = breakIndexes.map { points[it - 1].time to points[it].time }
        fun isVisible(time: Instant) = hidden.none { (from, to) -> time > from && time < to }
        return ActivityWorkoutSeries(
            heartRate = series.heartRate.filter { isVisible(it.time) },
            speed = series.speed.filter { isVisible(it.time) },
            cadence = series.cadence.filter { isVisible(it.time) },
            power = series.power.filter { isVisible(it.time) },
        )
    }
}

/**
 * The workout without the route near its start and its end, there also where the route comes past
 * again. Null without a route, and when nothing of it would be left.
 *
 * It starts and ends with the points that are left, and its distance is theirs, with none for a
 * hidden stretch: the time or the distance from the real start would say how far away that is.
 * What was only measured for the whole workout, such as the calories, is left out. So are the
 * notes: a watch writes figures there that it counted from the real start.
 */
internal fun ExerciseData.withoutRouteEnds(): WorkoutWithoutRouteEnds? {
    if (route.status != ExerciseRouteStatus.DATA || route.points.isEmpty()) return null
    val points = route.points.sortedBy { it.time }
    val hidden = (points.endPoints() + points.asReversed().endPoints()).map { it.nearestGridPoint() }.distinct()
    val kept = points.indices.filter { index ->
        hidden.all { (latitude, longitude) ->
            haversineMeters(points[index].latitude, points[index].longitude, latitude, longitude) > HiddenRouteEndMeters + GridReachMeters
        }
    }
    if (kept.size < 2) return null
    val visible = kept.map(points::get)
    val breaks = (1 until kept.size).filter { kept[it] - kept[it - 1] > 1 }
    val start = visible.first().time
    val end = visible.last().time
    return WorkoutWithoutRouteEnds(
        workout = ExerciseData(
            id = id,
            title = title,
            exerciseType = exerciseType,
            startTime = start,
            endTime = end,
            startZoneOffset = startZoneOffset,
            endZoneOffset = endZoneOffset,
            durationMs = end.toEpochMilli() - start.toEpochMilli(),
            source = source,
            totalDistanceMeters = visible.toContinuousRouteSegments(breaks).sumOf { RouteProgress.of(it)?.metersAt(end) ?: 0.0 },
            route = ExerciseRouteData(ExerciseRouteStatus.DATA, visible),
        ),
        breakIndexes = breaks,
    )
}

/**
 * The first point, and after a jump close to it every point up to the far side of the jump. A route
 * can begin with a stale fix: the real start is then the one past the jump.
 */
private fun List<ExerciseRoutePoint>.endPoints(): List<ExerciseRoutePoint> =
    take(take(minOf(PointsNearEnd, size / 2)).zipWithNext().indexOfLast { (a, b) -> a.jumpsTo(b) } + 2)

private fun ExerciseRoutePoint.jumpsTo(other: ExerciseRoutePoint): Boolean {
    val seconds = Duration.between(time, other.time).abs().toMillis() / 1_000.0
    return haversineMeters(latitude, longitude, other.latitude, other.longitude) / seconds > RouteProgress.MaxPlausibleMetersPerSecond
}

/**
 * The middle of the hidden circle. Points left out around the end itself would give it away as
 * their center, so the circle is around a point of a fixed grid, and is wider by [GridReachMeters].
 * Its limit: the grid and the radius are known, so where the visible route begins usually tells which
 * grid point it was. The end is then somewhere in a square of [GridStepDegrees], and where only one
 * house stands in it, that is the house.
 */
private fun ExerciseRoutePoint.nearestGridPoint(): Pair<Double, Double> {
    val row = Math.round(latitude / GridStepDegrees) * GridStepDegrees
    // A degree of longitude gets shorter away from the equator: the columns move apart to match.
    val columnStep = GridStepDegrees / cos(Math.toRadians(row)).coerceAtLeast(0.01)
    return row to Math.round(longitude / columnStep) * columnStep
}

private const val PointsNearEnd = 10

/** 556 m, so the nearest grid point is at most 394 m away. */
private const val GridStepDegrees = 0.005
private const val GridReachMeters = 395
