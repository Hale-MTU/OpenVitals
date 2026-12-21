package tech.mmarca.openvitals.features.activity

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.openvitals.ui.components.SessionPause

class RouteExplorerProfileTest {
    private val start = Instant.parse("2026-01-01T10:00:00Z")

    private fun fix(seconds: Long, latitude: Double, elevation: Double? = null) =
        ExerciseRoutePoint(start.plusSeconds(seconds), latitude, 0.0, elevation, null, null)

    @Test fun distanceSkipsTheGapButElapsedTimeIncludesIt() {
        val points = listOf(fix(5, 0.0), fix(15, 0.001), fix(90, 0.01), fix(100, 0.011))
        val profile = routeExplorerProfile(points, points.routeGapBreakIndexes(200), start, points.last().time, emptyList(), emptyList())

        assertEquals(RouteProfileMetric.DISTANCE, profile.metric)
        assertEquals(0.05f, profile.plot.first().xFraction, 0.001f)
        assertEquals(0.90f, profile.plot[2].xFraction, 0.001f)
        assertTrue(profile.plot[2].gapBefore)
        assertEquals(111.2, profile.positions[2].meters, 0.2)
        assertEquals(222.4, profile.positions.last().meters, 0.2)
    }

    @Test fun aPauseTakesNoneOfTheAxisAsInTheOtherSessionCharts() {
        val points = listOf(fix(0, 0.0), fix(10, 0.001), fix(70, 0.002), fix(80, 0.003))
        val pause = SessionPause(start.plusSeconds(10), start.plusSeconds(70))
        val profile = routeExplorerProfile(points, emptyList(), start, start.plusSeconds(80), listOf(pause), emptyList())

        assertEquals(0.5f, profile.plot[1].xFraction, 0.001f)
        assertEquals(0.5f, profile.plot[2].xFraction, 0.001f)
        assertEquals(Duration.ofSeconds(20), profile.axis.elapsedAt(profile.axis.fractionOf(points.last().time)))
    }

    @Test fun missingHeightsLeaveAHoleAndTheCursorMatchesTheActualFix() {
        val points = listOf(fix(0, 0.0, 36.0), fix(5, 0.001), fix(10, 0.002, 44.0))
        val profile = routeExplorerProfile(points, emptyList(), start, points.last().time, emptyList(), emptyList())

        assertEquals(RouteProfileMetric.ELEVATION, profile.metric)
        assertEquals(listOf(36.0, 44.0), profile.plot.map { it.value })
        assertEquals(points.last(), profile.positions[1].point)
        assertTrue(profile.plot[1].gapBefore)
        assertEquals(222.4, profile.positions.last().meters, 0.2)
    }

    @Test fun twoIsolatedMeasurementsDoNotHideTheRestOfTheRoute() {
        val points = List(8) { i -> fix(i * 15L, i * 0.0001, if (i == 0 || i == 7) 7.0 else null) }
        val speeds = listOf(0L, 105L).map { SpeedSample(start.plusSeconds(it), 1.0, "sensor") }
        val profile = routeExplorerProfile(points, emptyList(), start, points.last().time, emptyList(), speeds)

        assertEquals(RouteProfileMetric.DISTANCE, profile.metric)
        assertEquals(points, profile.positions.map { it.point })
        assertEquals(1.0, profile.positions.last().speed)
    }

    @Test fun speedStaysOnItsOwnLegAndDoesNotExtrapolateAcrossMissingSamples() {
        val points = listOf(fix(0, 0.0), fix(10, 0.001), fix(12, 0.02), fix(20, 0.021), fix(32, 0.022))
        val speeds = listOf(32L, 10L, 1L).map { SpeedSample(start.plusSeconds(it), 3.0, "sensor") }
        val profile = routeExplorerProfile(points, points.routeGapBreakIndexes(200), start, points.last().time, emptyList(), speeds)

        assertEquals(RouteProfileMetric.SPEED, profile.metric)
        assertEquals(listOf(points[0], points[1], points[4]), profile.positions.map { it.point })
        assertTrue(profile.plot.last().gapBefore)
        val sparse = routeExplorerProfile(points, listOf(2), start, points.last().time, emptyList(), listOf(speeds[1]))
        assertEquals(RouteProfileMetric.DISTANCE, sparse.metric)
        assertNull(sparse.positions[2].speed)
    }
}
