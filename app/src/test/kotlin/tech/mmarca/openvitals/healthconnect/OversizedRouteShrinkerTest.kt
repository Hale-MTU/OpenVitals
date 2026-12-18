package tech.mmarca.openvitals.healthconnect

import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OversizedRouteShrinkerTest {

    private val start = Instant.parse("2026-08-01T06:00:00Z")

    private fun route(points: Int): ExerciseRoute = ExerciseRoute(
        List(points) { i ->
            ExerciseRoute.Location(
                time = start.plusSeconds(i.toLong()),
                latitude = 40.0 + i * 1e-5,
                longitude = -3.0,
            )
        },
    )

    private fun session(
        points: Int,
        pauses: List<ExerciseSegment> = emptyList(),
        track: ExerciseRoute = route(points),
    ): ExerciseSessionRecord = ExerciseSessionRecord(
        startTime = start,
        startZoneOffset = null,
        endTime = start.plusSeconds(points.toLong() + 60),
        endZoneOffset = null,
        metadata = Metadata.manualEntry(clientRecordId = "s$points"),
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        title = "Long ride",
        segments = pauses,
        exerciseRoute = track,
    )

    private fun ExerciseSessionRecord.routePoints(): List<ExerciseRoute.Location> =
        (exerciseRouteResult as ExerciseRouteResult.Data).exerciseRoute.route

    @Test fun `reads the limit and actual size out of the platform message`() {
        val e = IllegalArgumentException("Record 0 exceeds single record size limit: 1000000, was: 1700644")
        assertEquals(1_000_000L to 1_700_644L, OversizedRouteShrinker.recordSizeOverrun(e))
    }

    @Test fun `an unrelated failure is not a size overrun`() {
        assertNull(OversizedRouteShrinker.recordSizeOverrun(IllegalStateException("rate limited")))
        assertNull(OversizedRouteShrinker.recordSizeOverrun(IllegalArgumentException("single record size limit: 10, was: 5")))
    }

    @Test fun `decimates by the overrun ratio keeping first and last point`() {
        val original = session(20_000)
        val shrunk = OversizedRouteShrinker.shrink(listOf(original), limit = 1_000_000L, was = 2_000_000L)!!
        val points = (shrunk.single() as ExerciseSessionRecord).routePoints()

        assertEquals(9_000, points.size)
        assertEquals(original.routePoints().first(), points.first())
        assertEquals(original.routePoints().last(), points.last())
        points.zipWithNext { a, b -> assertTrue(a.time.isBefore(b.time)) }
        assertEquals("Long ride", (shrunk.single() as ExerciseSessionRecord).title)
    }

    @Test fun `records without a route pass through untouched and alone yield null`() {
        val steps = StepsRecord(
            startTime = start,
            startZoneOffset = null,
            endTime = start.plusSeconds(60),
            endZoneOffset = null,
            count = 10,
            metadata = Metadata.manualEntry(),
        )
        assertNull(OversizedRouteShrinker.shrink(listOf<androidx.health.connect.client.records.Record>(steps), limit = 10L, was = 20L))

        val mixed = OversizedRouteShrinker.shrink(listOf<androidx.health.connect.client.records.Record>(steps, session(100)), limit = 10L, was = 20L)!!
        assertSame(steps, mixed[0])
        assertEquals(45, (mixed[1] as ExerciseSessionRecord).routePoints().size)
    }

    @Test fun `a size retry keeps the two sides of each pause even below the target`() {
        val pauses = listOf(
            ExerciseSegment(start.plusMillis(2_500), start.plusMillis(5_500), ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, 0),
            ExerciseSegment(start.plusSeconds(6), start.plusSeconds(9), ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, 0),
        )
        val original = session(12, pauses)
        val shrunk = OversizedRouteShrinker.shrink(listOf(original), limit = 1, was = 10)!!
        val saved = shrunk.single() as ExerciseSessionRecord
        assertEquals(listOf(0, 2, 6, 9, 11), saved.routePoints().map { original.routePoints().indexOf(it) })
        assertEquals(pauses, saved.segments)
        assertNull(OversizedRouteShrinker.shrink(shrunk, limit = 1, was = 10))
    }

    @Test fun `a pause leaves the remaining budget for evenly spaced fixes`() {
        val pause = ExerciseSegment(start.plusSeconds(17), start.plusSeconds(23), ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, 0)
        val shrunk = OversizedRouteShrinker.shrink(listOf(session(100, listOf(pause))), 10, 20)!!
        val times = (shrunk.single() as ExerciseSessionRecord).routePoints().map { it.time }
        assertEquals(45, times.size)
        assertTrue(times.containsAll(listOf(start, pause.startTime, pause.endTime, start.plusSeconds(99))))
        assertTrue(times.zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun `two size retries preserve the fixes on either side of a five hundred meter transfer`() {
        val pause = ExerciseSegment(
            start.plusSeconds(10_000), start.plusSeconds(10_060),
            ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, 0,
        )
        // Two straight 111 m legs separated by a 0.0045 degree jump in latitude.
        val points = (0..20_000).map { i ->
            val second = if (i <= 10_000) i else i + 59
            val offset = if (i <= 10_000) i else i - 10_001
            val base = if (i <= 10_000) 40.0 else 40.0055
            ExerciseRoute.Location(start.plusSeconds(second.toLong()), base + offset * 1e-7, -3.0)
        }
        val original = session(points.size, listOf(pause), ExerciseRoute(points))
        val first = requireNotNull(OversizedRouteShrinker.shrink(listOf(original), 5, 100))
        val second = requireNotNull(OversizedRouteShrinker.shrink(first, 5, 100))
        val saved = second.single() as ExerciseSessionRecord
        val times = saved.routePoints().map { it.time }
        assertTrue(times.containsAll(listOf(points.first().time, pause.startTime, pause.endTime, points.last().time)))
        assertEquals(listOf(pause), saved.segments)
        val before = saved.routePoints().single { it.time == pause.startTime }
        val after = saved.routePoints().single { it.time == pause.endTime }
        assertEquals(points[10_000], before)
        assertEquals(points[10_001], after)
    }

    @Test fun `decimation never repeats an index even for tiny targets`() {
        val points = route(7).route
        assertEquals(listOf(0, 3, 6), OversizedRouteShrinker.decimate(points, 3).map { points.indexOf(it) })
        assertEquals(listOf(0, 6), OversizedRouteShrinker.decimate(points, 2).map { points.indexOf(it) })
        assertEquals(7, OversizedRouteShrinker.decimate(points, 50).size)
    }
}
