package tech.mmarca.openvitals.core.geo

import java.time.Duration
import java.time.Instant
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

/** The speed along a route at one instant. */
data class RouteSpeed(val time: Instant, val metersPerSecond: Double)

/** The share of a distance covered in `[start, end)`. */
data class RouteDistanceInterval(val start: Instant, val end: Instant, val meters: Double)

/**
 * How far along a timed route the user had come at each instant: the series
 * a reader charts a workout with, speed and distance over time, where a
 * route and one distance for the whole session only say where and how far.
 *
 * Between two fixes the distance grows evenly. A fix that comes more than
 * [MovingLegSeconds] after the one before ends a stop, as auto-idle reads it:
 * the user stood still and covered the leg in its last seconds. A leg faster
 * than any activity is a jump in the track and adds nothing.
 */
class RouteProgress private constructor(
    private val millis: LongArray,
    private val meters: DoubleArray,
) {
    /** Metres along the route by [time]: none before the first fix, all of them after the last. */
    fun metersAt(time: Instant): Double = metersAtMillis(time.toEpochMilli())

    /**
     * The speed every [step] on whole seconds inside `[start, end)` that the route spans.
     * Each is the distance covered over the [window] centred on it, which irons out the
     * metre or two a fix wanders. Zero where the user stood still.
     */
    fun speeds(
        start: Instant,
        end: Instant,
        step: Duration = Duration.ofSeconds(1),
        window: Duration = Duration.ofSeconds(SpeedWindowSeconds),
    ): List<RouteSpeed> {
        val stepMillis = step.toMillis().coerceAtLeast(MillisPerSecond)
        val halfWindowMillis = window.toMillis().coerceAtLeast(MillisPerSecond) / 2
        val first = maxOf(millis.first(), start.toEpochMilli()).ceilToSecond()
        val last = minOf(millis.last(), end.toEpochMilli() - 1)
        if (first > last) return emptyList()
        return buildList {
            var time = first
            while (time <= last) {
                val covered = metersAtMillis(time + halfWindowMillis) - metersAtMillis(time - halfWindowMillis)
                add(RouteSpeed(Instant.ofEpochMilli(time), covered / (halfWindowMillis * 2 / 1_000.0)))
                time += stepMillis
            }
        }
    }

    /**
     * [totalMeters] cut into [interval]-long pieces of `[start, end)`, each holding the share
     * of it the route covered then. A piece the route covered none of is left out. Empty
     * when the route covers nothing inside the window.
     */
    fun distanceIntervals(
        start: Instant,
        end: Instant,
        totalMeters: Double,
        interval: Duration = Duration.ofMinutes(1),
    ): List<RouteDistanceInterval> {
        val covered = metersAt(end) - metersAt(start)
        if (!(covered > 0.0) || !(totalMeters > 0.0) || !start.isBefore(end)) return emptyList()
        val scale = totalMeters / covered
        return buildList {
            var pieceStart = start
            while (pieceStart.isBefore(end)) {
                val pieceEnd = minOf(pieceStart.plus(interval), end)
                val share = (metersAt(pieceEnd) - metersAt(pieceStart)) * scale
                if (share > 0.0) add(RouteDistanceInterval(pieceStart, pieceEnd, share))
                pieceStart = pieceEnd
            }
        }
    }

    private fun metersAtMillis(time: Long): Double {
        if (time <= millis.first()) return 0.0
        if (time >= millis.last()) return meters.last()
        val index = millis.binarySearch(time)
        if (index >= 0) return meters[index]
        val after = -index - 1
        val before = after - 1
        val fraction = (time - millis[before]).toDouble() / (millis[after] - millis[before])
        return meters[before] + (meters[after] - meters[before]) * fraction
    }

    private fun Long.ceilToSecond(): Long = Math.floorDiv(this + MillisPerSecond - 1, MillisPerSecond) * MillisPerSecond

    companion object {
        /** A fix this long after the last one ends a stop; auto-idle's default timeout. */
        const val MovingLegSeconds = 10L

        /** Faster than anything the app records: a jump in the track, not movement. */
        const val MaxPlausibleMetersPerSecond = 55.0

        private const val SpeedWindowSeconds = 5L
        private const val MillisPerSecond = 1_000L

        /**
         * Null for a route with fewer than two fixes in time or no distance along it. The leg that ends
         * at an index in [breakIndexes], counted over the fixes in time order, covers nothing: the
         * route was interrupted there and starts anew.
         */
        fun of(points: List<ExerciseRoutePoint>, breakIndexes: Set<Int> = emptySet()): RouteProgress? {
            val millis = ArrayList<Long>(points.size + 8)
            val meters = ArrayList<Double>(points.size + 8)
            var previous: ExerciseRoutePoint? = null
            var covered = 0.0
            for ((index, point) in points.sortedBy { it.time }.withIndex()) {
                val time = point.time.toEpochMilli()
                val last = previous
                if (last == null) {
                    millis += time
                    meters += 0.0
                    previous = point
                    continue
                }
                val elapsedMillis = time - last.time.toEpochMilli()
                if (elapsedMillis <= 0L) continue
                val leg = haversineMeters(last.latitude, last.longitude, point.latitude, point.longitude)
                val legMeters = leg.takeIf {
                    index !in breakIndexes && it.isFinite() && it / (elapsedMillis / 1_000.0) <= MaxPlausibleMetersPerSecond
                } ?: 0.0
                if (legMeters > 0.0 && elapsedMillis > MovingLegSeconds * MillisPerSecond) {
                    millis += time - MovingLegSeconds * MillisPerSecond
                    meters += covered
                }
                covered += legMeters
                millis += time
                meters += covered
                previous = point
            }
            if (millis.size < 2 || !(covered > 0.0)) return null
            return RouteProgress(millis.toLongArray(), meters.toDoubleArray())
        }
    }
}
