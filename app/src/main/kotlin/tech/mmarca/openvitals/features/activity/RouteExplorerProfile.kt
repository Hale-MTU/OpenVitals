package tech.mmarca.openvitals.features.activity

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.openvitals.core.geo.RouteProgress
import tech.mmarca.openvitals.ui.components.MetricLinePlotPoint
import tech.mmarca.openvitals.ui.components.SessionAxis
import tech.mmarca.openvitals.ui.components.SessionPause

internal enum class RouteProfileMetric { ELEVATION, SPEED, DISTANCE }

internal data class RoutePosition(
    val point: ExerciseRoutePoint,
    val meters: Double,
    val speed: Double?,
)

internal class RouteExplorerProfile(
    val axis: SessionAxis,
    val metric: RouteProfileMetric,
    val positions: List<RoutePosition>,
    val plot: List<MetricLinePlotPoint>,
) {
    val low = plot.minOf { it.value }
    val high = plot.maxOf { it.value }
}

/**
 * [points] and [breaks] are the same ordered fixes and segment starts the map draws. The axis counts
 * moving time across the session, as the elevation and speed cards' axes do, so a pause takes none of it.
 */
internal fun routeExplorerProfile(
    points: List<ExerciseRoutePoint>,
    breaks: List<Int>,
    start: Instant,
    end: Instant,
    pauses: List<SessionPause>,
    speedSamples: List<SpeedSample>,
): RouteExplorerProfile {
    val axis = SessionAxis(minOf(start, points.first().time), maxOf(end, points.last().time), pauses)
    val speeds = speedSamples.filter { it.metersPerSecond.isFinite() && it.metersPerSecond >= 0 }.sortedBy { it.time }
    val fixes = ArrayList<RoutePosition>(points.size)
    var from = 0
    var distance = 0.0
    for (until in breaks + points.size) {
        val leg = points.subList(from, until)
        val progress = RouteProgress.of(leg)
        for (point in leg) {
            val meters = distance + (progress?.metersAt(point.time) ?: 0.0)
            fixes += RoutePosition(point, meters, speeds.speedNear(point.time, leg.first().time, leg.last().time))
        }
        distance = fixes.last().meters
        from = until
    }

    // A sparse trace would make most fixes unreachable with the scrubber.
    val minimumSamples = maxOf(2, (fixes.size + 1) / 2)
    val metric = when {
        fixes.count { it.point.altitudeMeters?.isFinite() == true } >= minimumSamples -> RouteProfileMetric.ELEVATION
        fixes.count { it.speed != null } >= minimumSamples -> RouteProfileMetric.SPEED
        else -> RouteProfileMetric.DISTANCE
    }
    val positions = mutableListOf<RoutePosition>()
    val plot = mutableListOf<MetricLinePlotPoint>()
    val starts = breaks.toSet()
    var gap = false
    fixes.forEachIndexed { index, fix ->
        val value = when (metric) {
            RouteProfileMetric.ELEVATION -> fix.point.altitudeMeters?.takeIf { it.isFinite() }
            RouteProfileMetric.SPEED -> fix.speed
            RouteProfileMetric.DISTANCE -> fix.meters
        }
        if (value == null) {
            gap = true
        } else {
            positions += fix
            plot += MetricLinePlotPoint(axis.fractionOf(fix.point.time), value, gapBefore = gap || index in starts)
            gap = false
        }
    }
    return RouteExplorerProfile(axis, metric, positions, plot)
}

// GPS and speed may come from different clocks. Never borrow a sample across a route break.
private fun List<SpeedSample>.speedNear(time: Instant, first: Instant, last: Instant): Double? {
    val index = binarySearchBy(time) { it.time }
    if (index >= 0) return this[index].metersPerSecond
    val after = -index - 1
    return listOfNotNull(getOrNull(after - 1), getOrNull(after))
        .filter { it.time in first..last }
        .minByOrNull { abs(Duration.between(it.time, time).toMillis()) }
        ?.takeIf { Duration.between(it.time, time).abs() <= SpeedTolerance }
        ?.metersPerSecond
}

private val SpeedTolerance = Duration.ofSeconds(5)
