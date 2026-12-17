package tech.mmarca.openvitals.features.activity

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.ExerciseSegment
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.openvitals.core.geo.RouteGap

class SavedRouteAnalysisTest {
    @Test
    fun `heart rate interpolation requires short same-source brackets inside the same leg`() {
        val first = heart(0, 100)
        val last = heart(15, 130)
        fun read(seconds: Long, before: HeartRateSample? = first, after: HeartRateSample? = last,
                 start: Long = 0, end: Long = 30) = routeHeartRateAt(at(seconds), before, after, at(start), at(end))
        assertEquals(110.0, checkNotNull(read(5)), 1e-9)
        assertEquals(130.0, checkNotNull(read(15, before = null)), 0.0)
        assertNull(read(5, start = 1))
        assertNull(read(5, end = 14))
        assertNull(read(5, after = heart(16, 130)))
        assertNull(read(5, after = heart(15, 130, "different")))
        assertNull(read(5, before = null))
        assertNull(read(5, after = null))
    }

    @Test
    fun `a pause and a stored route break contribute no distance speed or histogram duration`() {
        val points = listOf(point(0, 0.000), point(5, 0.0001), point(7, 0.001), point(10, 0.002),
            point(15, 0.0021), point(20, 0.003), point(25, 0.0031))
        val pause = ExerciseSegmentData(at(5), at(10), ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, 0)
        val result = checkNotNull(savedRouteAnalysis(workout(points).copy(segments = listOf(pause)),
            listOf(RouteGap(at(15), at(20))), listOf(heart(4, 100), heart(11, 120))))
        assertEquals(listOf(at(0), at(5), at(10), at(15), at(20), at(25)), result.points.map { it.time })
        assertEquals(listOf(2, 4), result.breakIndexes)
        assertEquals(result.distanceMeters[1], result.distanceMeters[2], 0.0)
        assertEquals(result.distanceMeters[3], result.distanceMeters[4], 0.0)
        assertEquals(15_000L, result.histogram.sumOf { it.millis })
        assertFalse(SavedRouteMetric.HEART_RATE in result.traces)
        val colors = result.colors.getValue(SavedRouteMetric.SPEED)
        assertEquals(-1, colors[2])
        assertEquals(-1, colors[4])
    }

    @Test
    fun `missing altitude splits colors and chart runs while sea level and below remain observed`() {
        val result = checkNotNull(savedRouteAnalysis(workout(listOf(point(0, 0.0, -2.0), point(2, 0.0001, 0.0),
            point(4, 0.0002), point(6, 0.0003, 5.0), point(8, 0.0004, 7.0))), emptyList(), emptyList()))
        val trace = result.traces.getValue(SavedRouteMetric.ELEVATION)
        val colors = result.colors.getValue(SavedRouteMetric.ELEVATION)
        assertEquals(-2.0, trace.min, 0.0)
        assertEquals(0.0, trace.values[1], 0.0)
        assertTrue(trace.values[2].isNaN())
        assertTrue(result.hasBrokenElevation)
        assertTrue(colors[1] >= 0)
        assertEquals(-1, colors[2])
        assertEquals(-1, colors[3])
        assertTrue(colors[4] >= 0)
        assertFalse(SavedRouteMetric.HEART_RATE in result.traces)
    }

    @Test
    fun `heart rate coloring leaves route breaks and source changes uncolored`() {
        val points = (0L..5L).map { point(it * 5, it * 0.0001, it.toDouble()) }
        val hr = listOf(heart(0, 100), heart(5, 110), heart(10, 120), heart(15, 130),
            heart(20, 140, "other"), heart(25, 150, "other"))
        val result = checkNotNull(savedRouteAnalysis(workout(points), listOf(RouteGap(at(10), at(15))), hr))
        assertEquals(setOf(SavedRouteMetric.SPEED, SavedRouteMetric.ELEVATION, SavedRouteMetric.HEART_RATE), result.colors.keys)
        val colors = result.colors.getValue(SavedRouteMetric.HEART_RATE)
        assertEquals(listOf(false, true, true, false, false, true), colors.map { it >= 0 })
    }

    @Test
    fun `one fix or an unsampled gap yields no synthetic speed or histogram`() {
        val one = checkNotNull(savedRouteAnalysis(workout(listOf(point(0, 0.0))), emptyList(), emptyList()))
        val gap = checkNotNull(savedRouteAnalysis(workout(listOf(point(0, 0.0), point(31, 0.1))), emptyList(), emptyList()))
        assertTrue(one.traces.isEmpty())
        assertTrue(one.histogram.isEmpty())
        assertTrue(gap.histogram.isEmpty())
        assertEquals(listOf(1), gap.breakIndexes)
    }

    @Test
    fun `axis selection snaps to a measured point and keeps the first fix on a distance plateau`() {
        val axis = doubleArrayOf(0.0, 30.0, 30.0, 70.0)
        assertEquals(0, nearestRouteAxisIndex(axis, -1.0))
        assertEquals(1, nearestRouteAxisIndex(axis, 30.0))
        assertEquals(2, nearestRouteAxisIndex(axis, 40.0))
        assertEquals(3, nearestRouteAxisIndex(axis, 65.0))
        assertEquals(3, nearestRouteAxisIndex(axis, 71.0))
    }

    private fun workout(points: List<ExerciseRoutePoint>) = ExerciseData("test", null, 0, at(0), at(40), 40_000,
        "test", route = ExerciseRouteData(ExerciseRouteStatus.DATA, points))

    private fun at(seconds: Long) = Instant.EPOCH.plusSeconds(seconds)
    private fun point(seconds: Long, longitude: Double, altitude: Double? = null) =
        ExerciseRoutePoint(at(seconds), 0.0, longitude, altitude, null, null)
    private fun heart(seconds: Long, bpm: Long, source: String = "test") = HeartRateSample(at(seconds), bpm, source)
}
