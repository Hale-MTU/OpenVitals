package tech.mmarca.openvitals.features.activity

import java.time.Instant
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.geo.routeBreakIndexes
import tech.mmarca.openvitals.core.geo.routeGapsAt

internal const val WorkoutEndpointPrivacyMeters = 300

internal data class PrivateWorkoutRoute(val workout: ExerciseData, val gaps: List<RouteGap>)

/** A geometry-only copy. Original times, titles, totals, samples, markers and photos never reach its writers. */
internal fun ExerciseData.privateWorkoutRoute(gaps: List<RouteGap>, singleLeg: Boolean = false): PrivateWorkoutRoute? {
    val points = route.points.sortedBy { it.time }
    if (points.size < 2 || points.any { it.latitude !in -90.0..90.0 || it.longitude !in -180.0..180.0 }) return null
    val breaks = routeBreakIndexes(points, gaps).toHashSet()
    val legs = mutableListOf<MutableList<ExerciseRoutePoint>>()
    var previous: ExerciseRoutePoint? = null
    var previousStartDistance = 0.0
    var previousEndDistance = 0.0
    val radius = WorkoutEndpointPrivacyMeters + 1.0 // Keep rounded export coordinates outside the radius as well.
    points.forEachIndexed { index, point ->
        val startDistance = point.distanceTo(points.first())
        val endDistance = point.distanceTo(points.last())
        if (!startDistance.isFinite() || !endDistance.isFinite()) return null
        if (minOf(startDistance, endDistance) <= radius) {
            previous = null
        } else {
            val edge = previous?.let {
                // Bound the length even when a viewer interpolates in latitude/longitude, not on a sphere.
                111_700.0 * (kotlin.math.abs(point.latitude - it.latitude) + kotlin.math.abs(point.longitude - it.longitude))
            }
            // Along an edge a point in the protected area would violate at least one of these triangle bounds.
            if (edge == null || index in breaks || startDistance + previousStartDistance <= edge + 2 * radius ||
                endDistance + previousEndDistance <= edge + 2 * radius
            ) legs.add(mutableListOf())
            legs.last().add(point)
            previous = point
            previousStartDistance = startDistance
            previousEndDistance = endDistance
        }
    }
    val completeLegs = legs.filter { it.size >= 2 }
    val retained = if (singleLeg) listOfNotNull(completeLegs.maxByOrNull { it.size }) else completeLegs
    if (retained.isEmpty()) return null
    val retainedBreaks = mutableListOf<Int>()
    val safePoints = buildList {
        retained.forEach { leg ->
            if (isNotEmpty()) retainedBreaks.add(size)
            leg.forEach { point ->
                add(ExerciseRoutePoint(PrivacyRouteEpoch.plusSeconds(size.toLong()), point.latitude, point.longitude, null, null, null))
            }
        }
    }
    return PrivateWorkoutRoute(
        ExerciseData(
            id = "", title = null, exerciseType = 0, startTime = PrivacyRouteEpoch,
            endTime = safePoints.last().time, durationMs = (safePoints.size - 1) * 1000L, source = "",
            route = ExerciseRouteData(ExerciseRouteStatus.DATA, safePoints),
        ),
        safePoints.routeGapsAt(retainedBreaks),
    )
}

private fun ExerciseRoutePoint.distanceTo(other: ExerciseRoutePoint): Double =
    haversineMeters(latitude, longitude, other.latitude, other.longitude)

private val PrivacyRouteEpoch = Instant.parse("2000-01-01T00:00:00Z")

internal fun ExerciseData.routeForOutput(gaps: List<RouteGap>, hideEndpoints: Boolean, singleLeg: Boolean = false): PrivateWorkoutRoute =
    if (!hideEndpoints) PrivateWorkoutRoute(this, gaps)
    else requireNotNull(privateWorkoutRoute(gaps, singleLeg)) { "No route remains after endpoint privacy trimming." }
