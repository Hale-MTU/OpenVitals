package tech.mmarca.openvitals.features.activity

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.ceil
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.geo.routeBreakIndexes
import tech.mmarca.openvitals.ui.components.SessionAxis

internal enum class SavedRouteMetric { SPEED, ELEVATION, HEART_RATE }

internal val SavedRoutePalette = listOf("#006CB4", "#00847D", "#9B7500", "#C15019", "#A72456")

internal class SavedRouteTrace(val values: DoubleArray, val runs: IntArray) {
    val min = values.asSequence().filter(Double::isFinite).minOrNull() ?: 0.0
    val max = values.asSequence().filter(Double::isFinite).maxOrNull() ?: min
    fun fraction(value: Double): Double = if (max == min) 0.5 else (value - min) / (max - min)

    /** Bucket each connected edge; a missing endpoint has no color. Speed belongs to the arriving edge. */
    fun edgeColors(metric: SavedRouteMetric, breaks: Set<Int>): IntArray {
        return IntArray(values.size) { index ->
            val value = when {
                index == 0 || index in breaks -> Double.NaN
                metric == SavedRouteMetric.SPEED -> values[index]
                runs[index] == runs[index - 1] -> (values[index - 1] + values[index]) / 2.0
                else -> Double.NaN
            }
            if (value.isFinite()) (fraction(value) * SavedRoutePalette.size).toInt().coerceIn(SavedRoutePalette.indices) else -1
        }
    }
}

internal class SavedRouteAnalysis(
    val points: List<ExerciseRoutePoint>,
    val breakIndexes: List<Int>,
    val elapsedMillis: DoubleArray,
    val distanceMeters: DoubleArray,
    val traces: Map<SavedRouteMetric, SavedRouteTrace>,
    val histogram: List<SavedSpeedBin>,
) {
    val hasBrokenElevation = traces[SavedRouteMetric.ELEVATION]?.let { trace ->
        val first = trace.values.indexOfFirst(Double::isFinite)
        val last = trace.values.indexOfLast(Double::isFinite)
        trace.runs[first] != trace.runs[last]
    } ?: false

    val chartIndexes: IntArray = run {
        val stride = ceil(points.lastIndex.toDouble() / MaxChartIntervals).toInt().coerceAtLeast(1)
        ((0 until points.lastIndex step stride).toList() + points.lastIndex).toIntArray()
    }
    val colors: Map<SavedRouteMetric, IntArray> = breakIndexes.toHashSet().let { breaks ->
        traces.mapValues { (metric, trace) -> trace.edgeColors(metric, breaks) }.filterValues { colors -> colors.any { it >= 0 } }
    }
}

internal fun savedRouteAnalysis(
    workout: ExerciseData,
    gaps: List<RouteGap>,
    heartRate: List<HeartRateSample>,
): SavedRouteAnalysis? {
    if (workout.route.status != ExerciseRouteStatus.DATA || workout.route.points.isEmpty()) return null
    val ordered = workout.route.points.sortedBy { it.time }
    val storedBreaks = workout.routeBreakIndexes(ordered, gaps).toHashSet()
    val pauses = SessionAxis(workout.startTime, workout.endTime, workout.segments.toSessionPauses()).pauses
    var pauseIndex = 0
    val points = ArrayList<ExerciseRoutePoint>(ordered.size)
    val breaks = mutableListOf<Int>()
    var previousIndex = -1
    ordered.forEachIndexed { index, point ->
        if (!point.hasMapCoordinates() || point.time < workout.startTime || point.time > workout.endTime) return@forEachIndexed
        while (pauseIndex < pauses.size && pauses[pauseIndex].end <= point.time) pauseIndex++
        val pause = pauses.getOrNull(pauseIndex)
        if (pause != null && point.time > pause.start && point.time < pause.end) return@forEachIndexed
        val previous = points.lastOrNull()
        if (previous != null && (previousIndex != index - 1 || index in storedBreaks ||
                point.time <= previous.time || Duration.between(previous.time, point.time) > MaxGpsGap)
        ) breaks += points.size
        points += point
        previousIndex = index
    }
    if (points.isEmpty()) return null
    return measureSavedRoute(points, breaks, workout.startTime, heartRate)
}

internal fun measureSavedRoute(
    points: List<ExerciseRoutePoint>,
    breaks: List<Int>,
    start: Instant,
    heartRate: List<HeartRateSample>,
): SavedRouteAnalysis {
    val breakSet = breaks.toHashSet()
    val elapsed = DoubleArray(points.size) { Duration.between(start, points[it].time).toMillis().toDouble() }
    val distance = DoubleArray(points.size)
    val speed = DoubleArray(points.size) { Double.NaN }
    val altitude = DoubleArray(points.size) { points[it].altitudeMeters?.takeIf { value -> value in -12_000.0..100_000.0 } ?: Double.NaN }
    val bpm = DoubleArray(points.size) { Double.NaN }
    val heartSource = arrayOfNulls<String>(points.size)
    val measured = heartRate.filter { it.beatsPerMinute in 1..300 }.sortedBy { it.time }
    var legEnd = 0
    var legStart = 0
    var nextBreak = 0
    var heartIndex = 0
    for (index in points.indices) {
        val point = points[index]
        if (index == legEnd) {
            legStart = index
            legEnd = breaks.getOrNull(nextBreak++) ?: points.size
        } else {
            val before = points[index - 1]
            val delta = haversineMeters(before.latitude, before.longitude, point.latitude, point.longitude)
            if (delta.isFinite()) {
                distance[index] = delta
                val seconds = Duration.between(before.time, point.time).toNanos() / 1e9
                speed[index] = (delta / seconds).takeIf { it in 0.0..120.0 } ?: Double.NaN
            }
        }
        if (index > 0) distance[index] += distance[index - 1]
        while (heartIndex < measured.size && measured[heartIndex].time < point.time) heartIndex++
        val after = measured.getOrNull(heartIndex)
        bpm[index] = routeHeartRateAt(point.time, measured.getOrNull(heartIndex - 1), after,
            points[legStart].time, points[legEnd - 1].time) ?: Double.NaN
        if (bpm[index].isFinite()) heartSource[index] = after?.source
    }
    val traces = mapOf(SavedRouteMetric.SPEED to speed, SavedRouteMetric.ELEVATION to altitude, SavedRouteMetric.HEART_RATE to bpm)
        .filterValues { values -> values.any(Double::isFinite) }
        .mapValues { (metric, values) ->
            var run = 0
            SavedRouteTrace(values, IntArray(values.size) { index ->
                if (index == 0 || index in breakSet || !values[index - 1].isFinite() || !values[index].isFinite() ||
                    (metric == SavedRouteMetric.HEART_RATE && (heartSource[index] != heartSource[index - 1] ||
                        Duration.between(points[index - 1].time, points[index].time) > MaxHeartRateGap))
                ) run++
                run
            })
        }
    return SavedRouteAnalysis(points, breaks, elapsed, distance, traces, speedHistogram(speed, elapsed))
}

internal fun routeHeartRateAt(time: Instant, before: HeartRateSample?, after: HeartRateSample?, legStart: Instant, legEnd: Instant): Double? {
    if (time < legStart || time > legEnd || after == null) return null
    if (time == after.time) return after.beatsPerMinute.toDouble()
    if (before == null || before.time < legStart || after.time > legEnd || before.source != after.source) return null
    if (time <= before.time || time >= after.time) return null
    val span = Duration.between(before.time, after.time)
    if (span > MaxHeartRateGap) return null
    val fraction = Duration.between(before.time, time).toNanos().toDouble() / span.toNanos()
    return before.beatsPerMinute + (after.beatsPerMinute - before.beatsPerMinute) * fraction
}

/** Pick a recorded fix, not an interpolated position, even on a flat or broken part of the axis. */
internal fun nearestRouteAxisIndex(axis: DoubleArray, target: Double): Int {
    var low = 0
    var high = axis.size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (axis[middle] >= target) high = middle else low = middle + 1
    }
    val after = low
    return when {
        after == 0 -> 0
        after == axis.size -> axis.lastIndex
        target - axis[after - 1] <= axis[after] - target -> after - 1
        else -> after
    }
}

internal fun ExerciseRoutePoint.hasMapCoordinates(): Boolean = latitude in -90.0..90.0 && longitude in -180.0..180.0

internal fun nearestRouteFix(points: List<ExerciseRoutePoint>, latitude: Double, longitude: Double): Int? {
    val longitudeScale = kotlin.math.cos(Math.toRadians(latitude))
    return points.indices.minByOrNull { index ->
        val point = points[index]
        val dLat = point.latitude - latitude
        val lonDelta = abs(point.longitude - longitude)
        val dLon = minOf(lonDelta, 360.0 - lonDelta) * longitudeScale
        dLat * dLat + dLon * dLon
    }
}

internal data class SavedSpeedBin(val lower: Double, val upper: Double, val millis: Long)

private fun speedHistogram(speed: DoubleArray, elapsed: DoubleArray): List<SavedSpeedBin> {
    val maximum = speed.asSequence().filter(Double::isFinite).maxOrNull() ?: return emptyList()
    val width = ceil(maximum / SpeedBinCount).coerceAtLeast(1.0)
    val durations = LongArray(SpeedBinCount)
    for (index in 1 until speed.size) {
        if (!speed[index].isFinite()) continue
        val bin = (speed[index] / width).toInt().coerceAtMost(durations.lastIndex)
        durations[bin] += (elapsed[index] - elapsed[index - 1]).toLong()
    }
    return durations.mapIndexed { i, millis -> SavedSpeedBin(i * width, (i + 1) * width, millis) }
}

private val MaxGpsGap = Duration.ofSeconds(30)
private val MaxHeartRateGap = Duration.ofSeconds(15)
private const val MaxChartIntervals = 2048
private const val SpeedBinCount = 8
