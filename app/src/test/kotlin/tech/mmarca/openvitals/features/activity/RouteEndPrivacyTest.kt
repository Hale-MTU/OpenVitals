package tech.mmarca.openvitals.features.activity

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.cos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.FitRouteParser

/** A fix a minute, on the equator unless said otherwise, where 0.001 degrees of longitude are 111 m. */
class RouteEndPrivacyTest {
    private val start = Instant.parse("2026-03-01T08:00:00Z")

    @Test fun `the ends are left out, also where the route comes past again, and the line breaks there`() {
        // Out from home, back past it and on to the finish, 2.2 km away.
        val original = workout(0.0, 0.002, 0.006, 0.007, 0.001, 0.006, 0.008, 0.012, 0.018, 0.020)

        val hidden = checkNotNull(original.withoutRouteEnds())

        assertEquals(listOf(0.006, 0.007, 0.006, 0.008, 0.012), hidden.workout.route.points.map { it.longitude })
        assertTrue(original.route.points.containsAll(hidden.workout.route.points))
        // 111 m between the two points left: no gap setting would break the line there.
        assertEquals(listOf(2), hidden.breakIndexes)
    }

    @Test fun `at any latitude nothing within 300 m of an end is left, and little more than that is missing`() {
        // As far from a grid line as it gets, on one, near the pole, and across the date line.
        for ((latitude, longitude) in listOf(0.00099 to 0.00099, 41.40099 to 2.0, 59.4 to 24.7, -75.00099 to 0.0007, 89.9 to 5.0, 10.0 to 179.9995)) {
            val metersPerDegree = 111_195 * cos(Math.toRadians(latitude))
            // 3 km east, a fix every 10 m.
            val run = workout(*DoubleArray(301) { (longitude + it * 10 / metersPerDegree + 540) % 360 - 180 }, latitude = latitude)
            val left = checkNotNull(run.withoutRouteEnds()).workout.route.points
            for (end in listOf(run.route.points.first(), run.route.points.last())) {
                val nearest = left.minOf { haversineMeters(it.latitude, it.longitude, end.latitude, end.longitude) }
                assertTrue("$nearest m at $latitude", nearest > HiddenRouteEndMeters && nearest < 640)
            }
        }
    }

    @Test fun `ends anywhere in one grid cell leave the same points, so the cut does not point at the address`() {
        // The first and the last of these are 400 m from the ends themselves, and 500 m from the grid points.
        val visible = doubleArrayOf(0.0045, 0.006, 0.007, 0.012, 0.0155)
        val oneSide = checkNotNull(workout(-0.0009, *visible, 0.0191).withoutRouteEnds())
        val otherSide = checkNotNull(workout(0.0009, *visible, 0.0209).withoutRouteEnds())

        assertEquals(visible.toList(), oneSide.workout.route.points.map { it.longitude })
        assertEquals(oneSide.workout, otherSide.workout)
    }

    @Test fun `a route too short to leave anything has no such export`() {
        assertNull(workout(0.0, 0.001, 0.002).withoutRouteEnds())
        assertNull(workout().withoutRouteEnds())
    }

    @Test fun `a KMZ holds two tracks and no time before the first point left`() {
        val output = ByteArrayOutputStream()
        writeActivityRouteExport(
            workout(0.0, 0.006, 0.007, 0.001, 0.006, 0.008, 0.020), ActivityRouteExportFormat.KMZ, output,
            routeGapMeters = null, endsHidden = true,
        )

        val kml = ZipInputStream(output.toByteArray().inputStream()).use { it.nextEntry; it.readBytes().decodeToString() }

        assertEquals(2, Regex("<gx:Track>").findAll(kml).count())
        assertFalse(kml.contains("0.0010000"))
        assertFalse(kml.contains(start.toString()))
    }

    @Test fun `a FIT file covers only the stretch that is left, so nothing in it says how far the start is`() {
        val original = workout(0.0, 0.006, 0.007, 0.008, 0.020)
        val first = start.plusSeconds(60)
        val output = ByteArrayOutputStream()
        writeActivityWorkoutExport(
            workout = original,
            series = ActivityWorkoutSeries(
                heartRate = listOf(HeartRateSample(start, 151, "test"), HeartRateSample(first, 140, "test")),
                speed = listOf(SpeedSample(start, 9.0, "test"), SpeedSample(first, 2.0, "test")),
            ),
            format = ActivityWorkoutExportFormat.FIT_WITH_ROUTE,
            output = output,
            endsHidden = true,
        )

        val parsed = FitRouteParser.parse(output.toByteArray(), "run.fit")

        assertEquals(first, parsed.startTime)
        assertEquals(listOf(0.006, 0.007, 0.008), parsed.points.map { Math.round(it.longitude * 1_000) / 1_000.0 })
        assertEquals(listOf(140L), parsed.bleSamples.heartRateSamples.map { it.beatsPerMinute })
        assertEquals(start.plusSeconds(180), parsed.endTime)
        assertTrue("${parsed.distanceMeters} m", abs(parsed.distanceMeters - 222.4) < 1)
        assertNull(parsed.totalCaloriesKcal)
    }

    @Test fun `a file with hidden ends has its own name, from the time it starts at`() {
        val run = workout(0.0, 0.006, 0.007, 0.020)
        val time = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(ZoneId.systemDefault()).format(start.plusSeconds(60))

        assertEquals("morning-run-$time-ends-hidden.gpx", run.routeExportFileName(ActivityRouteExportFormat.GPX, endsHidden = true))
        assertNotEquals(
            run.workoutExportFileName(ActivityWorkoutExportFormat.FIT_WITH_ROUTE),
            run.workoutExportFileName(ActivityWorkoutExportFormat.FIT_WITH_ROUTE, endsHidden = true),
        )
        // No route in it, so nothing to hide.
        assertEquals(
            run.workoutExportFileName(ActivityWorkoutExportFormat.TCX),
            run.workoutExportFileName(ActivityWorkoutExportFormat.TCX, endsHidden = true),
        )
    }

    private fun workout(vararg longitudes: Double, latitude: Double = 0.0) = ExerciseData(
        id = "run",
        title = "Morning run",
        exerciseType = 56,
        startTime = start,
        endTime = start.plusSeconds(60L * longitudes.size),
        durationMs = 60_000L * longitudes.size,
        source = "test",
        totalDistanceMeters = 5_000.0,
        totalCaloriesKcal = 300.0,
        route = if (longitudes.isEmpty()) {
            ExerciseRouteData()
        } else {
            ExerciseRouteData(
                ExerciseRouteStatus.DATA,
                longitudes.mapIndexed { i, longitude -> ExerciseRoutePoint(start.plusSeconds(i * 60L), latitude, longitude, 60.0, 3.0, 4.0) },
            )
        },
    )
}
