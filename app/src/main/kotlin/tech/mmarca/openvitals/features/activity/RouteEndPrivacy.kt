package tech.mmarca.openvitals.features.activity

import kotlin.math.cos
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.openvitals.core.geo.RouteProgress

/** How far around its start and its end an exported route has no points. */
internal const val HiddenRouteEndMeters = 300

/** The part of a workout away from its route's ends, and where in its points a hidden stretch was cut out. */
internal class WorkoutWithoutRouteEnds(val workout: ExerciseData, val breakIndexes: List<Int>)

/**
 * The workout without the route near its start and its end, there also where the route comes past
 * again. Null without a route, and when nothing of it would be left.
 *
 * It starts and ends with the points that are left, and its distance is theirs: the time or the
 * distance from the real start would say how far away that is. What was only measured for the
 * whole workout, such as the calories, is left out.
 */
internal fun ExerciseData.withoutRouteEnds(): WorkoutWithoutRouteEnds? {
    if (route.status != ExerciseRouteStatus.DATA || route.points.isEmpty()) return null
    val points = route.points.sortedBy { it.time }
    val hidden = listOf(points.first().nearestGridPoint(), points.last().nearestGridPoint())
    val kept = points.indices.filter { index ->
        hidden.all { (latitude, longitude) ->
            haversineMeters(points[index].latitude, points[index].longitude, latitude, longitude) > HiddenRouteEndMeters + GridReachMeters
        }
    }
    if (kept.size < 2) return null
    val visible = kept.map(points::get)
    val start = visible.first().time
    val end = visible.last().time
    return WorkoutWithoutRouteEnds(
        workout = ExerciseData(
            id = id,
            title = title,
            notes = notes,
            exerciseType = exerciseType,
            startTime = start,
            endTime = end,
            startZoneOffset = startZoneOffset,
            endZoneOffset = endZoneOffset,
            durationMs = end.toEpochMilli() - start.toEpochMilli(),
            source = source,
            totalDistanceMeters = RouteProgress.of(visible)?.metersAt(end),
            route = ExerciseRouteData(ExerciseRouteStatus.DATA, visible),
        ),
        breakIndexes = (1 until kept.size).filter { kept[it] - kept[it - 1] > 1 },
    )
}

/**
 * The middle of the hidden circle. Points left out around the end itself would give it away as
 * their center, so the circle is around a point of a fixed grid, and is wider by [GridReachMeters].
 * Its limit: with an end right between two grid points, two files can be cut around different ones,
 * and together say that it is on the line between them.
 */
private fun ExerciseRoutePoint.nearestGridPoint(): Pair<Double, Double> {
    val row = Math.round(latitude / GridStepDegrees) * GridStepDegrees
    // A degree of longitude gets shorter away from the equator: the columns move apart to match.
    val columnStep = GridStepDegrees / cos(Math.toRadians(row)).coerceAtLeast(0.01)
    return row to Math.round(longitude / columnStep) * columnStep
}

/** 222 m, so the nearest grid point is at most 158 m away. */
private const val GridStepDegrees = 0.002
private const val GridReachMeters = 160
