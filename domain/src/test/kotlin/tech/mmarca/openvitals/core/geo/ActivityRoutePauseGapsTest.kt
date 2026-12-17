package tech.mmarca.openvitals.core.geo

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.SplitSource
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.ExerciseSegment
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.healthcalculations.model.ExerciseSessionRecord

class ActivityRoutePauseGapsTest {
    private val start = Instant.parse("2026-01-01T10:00:00Z")
    private val pause = ActivityPauseInterval(start.plusSeconds(10), start.plusSeconds(20))
    private val points = listOf(
        point(0, 0.0, 10.0),
        point(9, 0.001, 10.0),
        point(20, 0.02, 100.0),
        point(25, 0.021, 100.0),
    )

    @Test fun `a pause breaks the leg to the first point after it only`() {
        assertEquals(listOf(2), points.pauseRouteBreakIndexes(listOf(pause)))
        assertEquals(listOf(2), points.pauseRouteBreakIndexes(listOf(pause, pause)))
        assertTrue(points.drop(2).pauseRouteBreakIndexes(listOf(pause)).isEmpty())
        assertTrue(points.take(2).pauseRouteBreakIndexes(listOf(pause)).isEmpty())
    }

    @Test fun `pause gaps do not become backfilled distance or climb`() {
        val workout = workout(points)
        val backfilled = workout.withPauseAwareRouteMetrics()
        assertEquals(222.4, backfilled.totalDistanceMeters!!, 1.0)
        assertNull(backfilled.elevationGainedMeters)
        assertEquals(0.0, points.routeElevationGainWithoutBridges(listOf(2)), 0.0)
        val withoutAnyLegs = workout(listOf(points[1], points[2])).withPauseAwareRouteMetrics()
        assertNull(withoutAnyLegs.totalDistanceMeters)
        assertNull(withoutAnyLegs.elevationGainedMeters)

        val recordedDistance = workout.copy(totalDistanceMeters = 230.0)
        assertEquals(230.0, recordedDistance.withPauseAwareRouteMetrics().totalDistanceMeters!!, 0.0)
        assertEquals(222.4, recordedDistance.withPauseAwareRouteMetrics(preferRouteDistance = true).totalDistanceMeters!!, 1.0)
    }

    @Test fun `a split spanning a gap is never labeled as measured from the route`() {
        val workout = workout(points).withPauseAwareRouteMetrics()
        val splits = buildActivitySplitsWithoutPauseBridges(workout, points, emptyList(), emptyList(), 100.0)
        assertEquals(SplitSource.ESTIMATED, splits.source)
        assertEquals(222.4, splits.splits.sumOf { it.distanceMeters }, 1.0)
        assertTrue(splits.splits.sumOf { it.elapsedMs } in 19_998L..20_000L)
    }

    @Test fun `observed gap survives Health Connect millisecond precision without removing active time`() {
        val gap = RouteGap(points[1].time.plusNanos(10), points[2].time.plusNanos(10))
        val source = workout(points).copy(segments = emptyList()).withPauseAwareRouteMetrics(routeGaps = listOf(gap))
        assertEquals(listOf(2), source.routeBreakIndexes(points, listOf(gap)))
        assertEquals(222.4, source.totalDistanceMeters!!, 1.0)
        assertTrue(source.recordedPauseIntervals().isEmpty())
        val splits = buildActivitySplitsWithoutPauseBridges(source, points, emptyList(), emptyList(), 100.0, listOf(gap))
        assertEquals(SplitSource.ESTIMATED, splits.source)
        assertTrue(splits.splits.sumOf { it.elapsedMs } in 29_998L..30_000L)
        val timeSplits = routeTimeSplitsWithoutElevationBridges(points, listOf(2), 10_000)
        assertEquals(listOf(1, 3), timeSplits.map { it.index })
        assertEquals(0.0, timeSplits.sumOf { it.climbMeters }, 0.0)
    }

    private fun workout(routePoints: List<ExerciseRoutePoint>) = ExerciseData(
        id = "synthetic",
        title = null,
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        startTime = start,
        endTime = start.plusSeconds(30),
        durationMs = 30_000L,
        source = "test",
        route = ExerciseRouteData(status = ExerciseRouteStatus.DATA, points = routePoints),
        segments = listOf(ExerciseSegmentData(pause.startTime, pause.endTime, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, 0)),
    )

    private fun point(seconds: Long, latitude: Double, altitude: Double) = ExerciseRoutePoint(
        time = start.plusSeconds(seconds),
        latitude = latitude,
        longitude = 0.0,
        altitudeMeters = altitude,
        horizontalAccuracyMeters = null,
        verticalAccuracyMeters = null,
    )
}
