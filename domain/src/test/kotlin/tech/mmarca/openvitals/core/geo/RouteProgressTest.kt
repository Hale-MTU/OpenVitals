package tech.mmarca.openvitals.core.geo

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

class RouteProgressTest {

    @Test
    fun `a steady run reads its own pace on every second it spans`() {
        val progress = RouteProgress.of(run(seconds = 0..120, metersPerSecond = 3.0))!!

        val speeds = progress.speeds(Start, Start.plusSeconds(600))

        assertEquals(Start, speeds.first().time)
        assertEquals(Start.plusSeconds(120), speeds.last().time)
        // Away from the ends the window sees nothing but the run.
        speeds.filter { it.time.isAfter(Start.plusSeconds(3)) && it.time.isBefore(Start.plusSeconds(117)) }
            .forEach { assertEquals(3.0, it.metersPerSecond, 0.01) }
    }

    @Test
    fun `a stop reads as standing still, and the leg after it is covered in its last seconds`() {
        // Moving for a minute, then the next fix only 60 s later and 20 m on: the user waited.
        val moving = run(seconds = 0..60, metersPerSecond = 3.0)
        val afterStop = point(Start.plusSeconds(120), metersNorth = 180.0 + 20.0)
        val progress = RouteProgress.of(moving + afterStop)!!

        val speeds = progress.speeds(Start, Start.plusSeconds(121)).associate { it.time to it.metersPerSecond }

        assertEquals(0.0, speeds.getValue(Start.plusSeconds(90)), 0.0)
        assertEquals(0.0, speeds.getValue(Start.plusSeconds(107)), 0.0)
        assertEquals(2.0, speeds.getValue(Start.plusSeconds(115)), 0.01)
        assertEquals(200.0, progress.metersAt(Start.plusSeconds(120)), 0.5)
    }

    @Test
    fun `a jump in the track adds no distance`() {
        val before = run(seconds = 0..10, metersPerSecond = 3.0)
        val jump = point(Start.plusSeconds(11), metersNorth = 30.0 + 5_000.0)
        val after = point(Start.plusSeconds(12), metersNorth = 30.0 + 5_003.0)

        val progress = RouteProgress.of(before + jump + after)!!

        assertEquals(33.0, progress.metersAt(Start.plusSeconds(12)), 0.5)
    }

    @Test
    fun `the session's distance is spread over the minutes the route covered it in`() {
        // Ten minutes at 3 m/s inside an eleven-minute session: 1,800 m by the route, 1,850 m stored.
        val progress = RouteProgress.of(run(seconds = 30..630, metersPerSecond = 3.0))!!

        val intervals = progress.distanceIntervals(Start, Start.plusSeconds(660), totalMeters = 1_850.0)

        assertEquals(11, intervals.size)
        assertEquals(1_850.0, intervals.sumOf { it.meters }, 1e-6)
        assertTrue(intervals.all { Duration.between(it.start, it.end) <= Duration.ofMinutes(1) })
        // A full minute of the run holds a full minute of it, scaled to the stored total.
        assertEquals(180.0 * 1_850.0 / 1_800.0, intervals[3].meters, 0.01)
        assertEquals(Start.plusSeconds(600), intervals.last().start)
        assertEquals(Start.plusSeconds(660), intervals.last().end)
    }

    @Test
    fun `a minute without movement holds no distance`() {
        val progress = RouteProgress.of(
            run(seconds = 0..60, metersPerSecond = 3.0) + point(Start.plusSeconds(200), metersNorth = 190.0),
        )!!

        val intervals = progress.distanceIntervals(Start, Start.plusSeconds(240), totalMeters = 190.0)

        assertEquals(listOf(Start, Start.plusSeconds(180)), intervals.map { it.start })
        assertEquals(190.0, intervals.sumOf { it.meters }, 1e-6)
    }

    @Test
    fun `a route that goes nowhere has no progress`() {
        assertNull(RouteProgress.of(emptyList()))
        assertNull(RouteProgress.of(listOf(point(Start, 0.0))))
        assertNull(RouteProgress.of(listOf(point(Start, 0.0), point(Start.plusSeconds(10), 0.0))))
        // Two fixes stamped the same instant are one fix.
        assertNull(RouteProgress.of(listOf(point(Start, 0.0), point(Start, 10.0))))
    }

    @Test
    fun `speeds stay inside the window they are asked for`() {
        val progress = RouteProgress.of(run(seconds = 0..120, metersPerSecond = 3.0))!!

        val speeds = progress.speeds(Start.plusMillis(10_500), Start.plusSeconds(20), step = Duration.ofSeconds(2))

        assertEquals(
            (11L..19L step 2).map { Start.plusSeconds(it) },
            speeds.map { it.time },
        )
    }

    private fun run(seconds: IntRange, metersPerSecond: Double): List<ExerciseRoutePoint> =
        seconds.map { second -> point(Start.plusSeconds(second.toLong()), metersNorth = second * metersPerSecond) }

    /** A fix [metersNorth] north of the origin; a degree of latitude is 111,194.93 m on the haversine sphere. */
    private fun point(time: Instant, metersNorth: Double) = ExerciseRoutePoint(
        time = time,
        latitude = 41.0 + metersNorth / MetersPerDegree,
        longitude = 2.0,
        altitudeMeters = null,
        horizontalAccuracyMeters = null,
        verticalAccuracyMeters = null,
    )

    private companion object {
        val Start: Instant = Instant.parse("2026-12-10T08:00:00Z")
        const val MetersPerDegree = 111_194.926644
    }
}
