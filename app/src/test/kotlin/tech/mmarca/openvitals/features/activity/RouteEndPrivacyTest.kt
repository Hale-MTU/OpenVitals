package tech.mmarca.openvitals.features.activity

import android.content.Context
import android.net.Uri
import androidx.health.connect.client.records.ExerciseSegment
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.healthcalculations.model.ActivityCadenceKind
import tech.mmarca.healthcalculations.model.ActivityCadenceSample
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.openvitals.core.fit.FitDecoder
import tech.mmarca.openvitals.domain.model.PowerSample
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.FitRouteParser

/** A fix a minute, on the equator unless said otherwise, where 0.001 degrees of longitude are 111 m. */
class RouteEndPrivacyTest {
    private val start = Instant.parse("2026-03-01T08:00:00Z")

    @Test fun `the ends are left out, also where the route comes past again, and the line breaks there`() {
        // Out from home, back past it and on to the finish, 3.3 km away.
        val original = workout(0.0, 0.002, 0.008, 0.009, 0.001, 0.008, 0.010, 0.014, 0.025, 0.030)

        val hidden = checkNotNull(original.withoutRouteEnds())

        assertEquals(listOf(0.008, 0.009, 0.008, 0.010, 0.014), hidden.workout.route.points.map { it.longitude })
        assertTrue(original.route.points.containsAll(hidden.workout.route.points))
        // 111 m between the two points left: no gap setting would break the line there.
        assertEquals(listOf(2), hidden.breakIndexes)
    }

    @Test fun `past a stale fix at either end the real one is hidden too`() {
        // 5.6 km in a minute.
        val staleStart = checkNotNull(workout(-0.05, 0.0, 0.002, 0.009, 0.010, 0.017, 0.030).withoutRouteEnds())
        val staleEnd = checkNotNull(workout(0.0, 0.009, 0.010, 0.017, 0.028, 0.030, 0.080).withoutRouteEnds())

        assertEquals(listOf(0.009, 0.010, 0.017), staleStart.workout.route.points.map { it.longitude })
        assertEquals(listOf(0.009, 0.010, 0.017), staleEnd.workout.route.points.map { it.longitude })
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
                assertTrue("$nearest m at $latitude", nearest > HiddenRouteEndMeters && nearest < 1_100)
            }
        }
    }

    @Test fun `ends anywhere in one grid cell leave the same points, so the cut does not point at the address`() {
        // The first and the last of these are 460 m from the ends themselves, and 720 m from the grid points.
        val visible = doubleArrayOf(0.0065, 0.009, 0.010, 0.017, 0.0235)
        val oneSide = checkNotNull(workout(-0.0024, *visible, 0.0276).withoutRouteEnds())
        val otherSide = checkNotNull(workout(0.0024, *visible, 0.0324).withoutRouteEnds())

        assertEquals(visible.toList(), oneSide.workout.route.points.map { it.longitude })
        assertEquals(oneSide.workout, otherSide.workout)
    }

    @Test fun `a route too short to leave anything has no such export`() {
        assertNull(workout(0.0, 0.001, 0.002).withoutRouteEnds())
        assertNull(workout().withoutRouteEnds())
    }

    @Test fun `a KMZ holds two tracks, no time before the first point left and no notes`() {
        val output = ByteArrayOutputStream()
        writeActivityRouteExport(
            workout(0.0, 0.008, 0.009, 0.001, 0.008, 0.010, 0.030), ActivityRouteExportFormat.KMZ, output,
            routeGapMeters = null, endsHidden = true,
        )

        val kml = ZipInputStream(output.toByteArray().inputStream()).use { it.nextEntry; it.readBytes().decodeToString() }

        assertEquals(2, Regex("<gx:Track>").findAll(kml).count())
        assertFalse(kml.contains("0.0010000"))
        assertFalse(kml.contains(start.toString()))
        assertFalse(kml.contains("Best km"))
    }

    @Test fun `a FIT file covers only the stretch that is left, so nothing in it says how far the start is`() {
        val original = workout(0.0, 0.008, 0.009, 0.010, 0.030)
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
        assertEquals(listOf(0.008, 0.009, 0.010), parsed.points.map { Math.round(it.longitude * 1_000) / 1_000.0 })
        assertEquals(listOf(140L), parsed.bleSamples.heartRateSamples.map { it.beatsPerMinute })
        assertEquals(start.plusSeconds(180), parsed.endTime)
        assertTrue("${parsed.distanceMeters} m", abs(parsed.distanceMeters - 222.4) < 1)
        assertNull(parsed.totalCaloriesKcal)
    }

    @Test fun `a FIT file has no sample from a pass by an end, and no distance for it`() {
        // Home again after 4 minutes, between the points at 2 and at 5.
        val original = workout(0.0, 0.008, 0.009, 0.001, 0.0, 0.011, 0.012, 0.030)
        val times = listOf(60L, 120L, 121L, 240L, 299L, 300L, 360L).map(start::plusSeconds)
        val output = ByteArrayOutputStream()
        writeActivityWorkoutExport(
            workout = original,
            series = ActivityWorkoutSeries(
                heartRate = times.map { HeartRateSample(it, 140, "test") },
                speed = times.map { SpeedSample(it, 2.0, "test") },
                cadence = times.map { ActivityCadenceSample(it, 160.0, ActivityCadenceKind.STEPS, "test") },
                power = times.map { PowerSample(it, 200.0) },
            ),
            format = ActivityWorkoutExportFormat.FIT_WITH_ROUTE,
            output = output,
            endsHidden = true,
        )

        val parsed = FitRouteParser.parse(output.toByteArray(), "run.fit")

        val visible = listOf(60L, 120L, 300L, 360L).map(start::plusSeconds)
        assertEquals(visible, parsed.points.map { it.time })
        assertEquals(visible, parsed.bleSamples.heartRateSamples.map { it.time })
        assertEquals(visible, parsed.bleSamples.speedSamples.map { it.time })
        assertEquals(visible, parsed.bleSamples.powerSamples.map { it.time })
        assertTrue("${parsed.distanceMeters} m", abs(parsed.distanceMeters - 222.4) < 1)
    }

    @Test fun `the FIT timer stands still in a pause and in a hidden stretch, and a pause there is not told`() {
        // Home again between the points at 2 and at 5 minutes. Paused before the first point left, at home, and on the way.
        val original = workout(0.0, 0.008, 0.009, 0.001, 0.0, 0.011, 0.012, 0.013, 0.014, 0.030)
            .copy(segments = listOf(pause(10, 30), pause(170, 250), pause(360, 420)))
        val output = ByteArrayOutputStream()
        writeActivityWorkoutExport(original, ActivityWorkoutSeries(), ActivityWorkoutExportFormat.FIT_WITH_ROUTE, output, endsHidden = true)

        val messages = FitDecoder.readFile(output.toByteArray(), 0).messages

        val timer = messages.filter { it.globalMessageNumber == FitEvent }
            .map { Instant.parse("1989-12-31T00:00:00Z").plusSeconds(it.timestamp!!).epochSecond - start.epochSecond }
        assertEquals(listOf(60L, 120L, 300L, 360L, 420L, 480L), timer)
        val session = messages.single { it.globalMessageNumber == FitSession }
        assertEquals(420_000L, session.values[FitTotalElapsedTime])
        assertEquals(180_000L, session.values[FitTotalTimerTime])
        // 111 m in each minute the timer ran, as the records add up to.
        val meters = session.values.getValue(FitTotalDistance) / 100.0
        assertTrue("$meters m", abs(meters - 333.6) < 1)
        assertEquals(meters, messages.last { it.globalMessageNumber == FitRecord }.values.getValue(FitRecordDistance) / 100.0, 0.01)
    }

    @Test fun `a pause that begins or ends in a hidden stretch gives no time inside it`() {
        fun pausesLeft(vararg pauses: ExerciseSegmentData) =
            checkNotNull(workout(0.0, 0.008, 0.009, 0.001, 0.0, 0.011, 0.012, 0.030).copy(segments = pauses.toList()).withoutRouteEnds())
                .workout.segments

        assertEquals(listOf(pause(120, 300)), pausesLeft())
        assertEquals(listOf(pause(90, 300)), pausesLeft(pause(90, 200)))
        assertEquals(listOf(pause(120, 330)), pausesLeft(pause(200, 330)))
    }

    @Test fun `saving over a longer file leaves nothing of it`() = runTest {
        val destination = mockk<Uri>()
        val context = mockk<Context>()
        // Only "wt" is answered: "w" does not promise to empty the file.
        every { context.contentResolver.openOutputStream(destination, "wt") } answers { ByteArrayOutputStream() }
        val run = workout(0.0, 0.008, 0.009, 0.030)

        assertTrue(context.saveActivityRouteExport(run, ActivityRouteExportFormat.KMZ, destination, routeGapMeters = null, endsHidden = true).isSuccess)
        assertTrue(
            context.saveActivityWorkoutExport(run, ActivityWorkoutSeries(), ActivityWorkoutExportFormat.FIT_WITH_ROUTE, destination, endsHidden = true).isSuccess,
        )
    }

    @Test fun `a file with hidden ends has its own name, from the time it starts at`() {
        val run = workout(0.0, 0.008, 0.009, 0.030)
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

    private fun pause(from: Long, until: Long) =
        ExerciseSegmentData(start.plusSeconds(from), start.plusSeconds(until), ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, repetitions = 0)

    private fun workout(vararg longitudes: Double, latitude: Double = 0.0) = ExerciseData(
        id = "run",
        title = "Morning run",
        notes = "Best km 10 at 4:46/km",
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

    private companion object {
        const val FitSession = 18
        const val FitRecord = 20
        const val FitEvent = 21
        const val FitRecordDistance = 5
        const val FitTotalElapsedTime = 7
        const val FitTotalTimerTime = 8
        const val FitTotalDistance = 9
    }
}
