package tech.mmarca.openvitals.features.activity

import java.io.ByteArrayOutputStream
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.FitRouteParser
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.RouteFileParser

class WorkoutEndpointPrivacyTest {
    @Test fun `loops do not expose endpoints or reconnect visits across a hidden zone`() {
        val original = workout(0.0, .001, .004, .005, .006, .001, .004, .005, .006, .010, .020)
        val points = original.route.points
        val gaps = listOf(RouteGap(points[7].time, points[8].time))
        val safe = checkNotNull(original.privateWorkoutRoute(gaps))
        val expected = listOf(.004, .005, .006, .004, .005, .006, .010)
        assertEquals(expected, safe.workout.route.points.map { it.longitude })
        assertEquals(2, safe.gaps.size)
        assertEquals(11, original.route.points.size)
        val output = ByteArrayOutputStream()
        writeActivityRouteExport(original, ActivityRouteExportFormat.KML, output, gaps, hideEndpoints = true)
        val kml = output.toString(Charsets.UTF_8.name())
        val parsed = RouteFileParser.parseFile(output.toByteArray(), "activity-route.kml")
        assertEquals(expected, parsed.points.map { it.longitude })
        assertEquals(2, parsed.routeGaps.size)
        listOf("Fake address", "Private note", original.startTime.toString(), "0.0010000", "0.0200000").forEach {
            assertFalse(kml.contains(it))
        }
        assertNull(safe.workout.averageHeartRateBpm)
        assertNull(safe.workout.totalDistanceMeters)
        assertEquals("activity-route.kml", original.routeExportFileName(ActivityRouteExportFormat.KML, hideEndpoints = true))
    }

    @Test fun `fit does not include samples or bridge an edge that crosses an endpoint zone`() {
        val original = workout(0.0, .004, .005, -.004, -.005, -.006, -.020)
        val output = ByteArrayOutputStream()
        writeActivityWorkoutExport(
            original, ActivityWorkoutSeries(heartRate = listOf(HeartRateSample(original.startTime, 151, "test"))),
            ActivityWorkoutExportFormat.FIT_WITH_ROUTE, output, hideEndpoints = true,
        )
        val parsed = FitRouteParser.parse(output.toByteArray(), "activity-route.fit")
        assertEquals(3, parsed.points.size)
        assertEquals(-.004, parsed.points.first().longitude, .000001)
        assertEquals(-.006, parsed.points.last().longitude, .000001)
        assertEquals(emptyList<Any>(), parsed.bleSamples.heartRateSamples)
        assertNull(parsed.name)
        assertFalse(parsed.startTime == original.startTime)
    }

    @Test fun `a short route has no private copy`() {
        assertNull(workout(0.0, .001, .002).privateWorkoutRoute(emptyList()))
    }

    private fun workout(vararg longitudes: Double): ExerciseData {
        val start = Instant.parse("2026-03-01T04:05:06Z")
        return ExerciseData(
            id = "workout-id", title = "Fake address", exerciseType = 56, notes = "Private note",
            startTime = start, endTime = start.plusSeconds(600), durationMs = 600_000, source = "test",
            averageHeartRateBpm = 151, totalDistanceMeters = 7354.0,
            route = ExerciseRouteData(ExerciseRouteStatus.DATA, longitudes.mapIndexed { i, longitude ->
                ExerciseRoutePoint(start.plusSeconds(i * 5L), 0.0, longitude, 60.0, 3.0, 4.0)
            }),
        )
    }
}
