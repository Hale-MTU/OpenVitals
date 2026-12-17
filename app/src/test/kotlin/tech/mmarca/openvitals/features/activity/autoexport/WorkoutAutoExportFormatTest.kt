package tech.mmarca.openvitals.features.activity.autoexport

import androidx.health.connect.client.records.ExerciseSessionRecord
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.domain.model.ActivityExerciseSegmentWrite
import tech.mmarca.openvitals.domain.model.ActivityRecordSource
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.domain.model.BleHeartRateSample
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.FitRouteParser

class WorkoutAutoExportFormatTest {
    private val start = Instant.parse("2026-05-26T08:00:00Z")
    private val request = ActivityWriteRequest(
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        startTime = start,
        endTime = start.plusSeconds(60),
        routePoints = listOf(point(10, 12.3456), point(20, 12.3467)),
        bleSamples = BleRecordingSampleBuffer(heartRateSamples = listOf(BleHeartRateSample(start.plusSeconds(10), 147))),
    )

    @Test fun `route-free FIT drops coordinates from an outdoor recording but keeps heart rate`() {
        val parsed = FitRouteParser.parse(fit(WorkoutAutoExportFormat.FIT))
        assertTrue(parsed.points.isEmpty())
        assertEquals(listOf(147L), parsed.bleSamples.heartRateSamples.map { it.beatsPerMinute })
    }

    @Test fun `FIT with route keeps the recorded coordinates only when selected`() {
        val parsed = FitRouteParser.parse(fit(WorkoutAutoExportFormat.FIT_WITH_ROUTE))
        assertEquals(2, parsed.points.size)
        assertEquals(12.3456, parsed.points.first().latitude, 0.00001)
    }

    @Test fun `automatic KMZ keeps pause gaps without including marker attachments`() {
        val pause = ActivityPauseInterval(start.plusSeconds(12), start.plusSeconds(18))
        val requests = listOf(
            request.copy(pauseIntervals = listOf(pause)),
            request.copy(exerciseSegments = listOf(ActivityExerciseSegmentWrite(pause.startTime, pause.endTime, EXERCISE_SEGMENT_TYPE_PAUSE))),
        )
        for (paused in requests) {
            val output = ByteArrayOutputStream()
            WorkoutAutoExportFormat.KMZ.write(paused, "test", output)
            ZipInputStream(output.toByteArray().inputStream()).use { zip ->
                assertEquals("doc.kml", zip.nextEntry.name)
                val kml = zip.readBytes().decodeToString()
                assertTrue(kml.contains("<gx:MultiTrack><gx:interpolate>0</gx:interpolate>"))
                assertEquals(2, Regex("<gx:Track>").findAll(kml).count())
                assertFalse(kml.contains("<img"))
                assertNull(zip.nextEntry)
            }
        }
    }

    @Test fun `automatic KMZ keeps a GPS dropout without inventing a pause`() {
        val points = request.routePoints
        val gapped = request.copy(routeGaps = listOf(RouteGap(points.first().time, points.last().time)))
        val output = ByteArrayOutputStream()
        WorkoutAutoExportFormat.KMZ.write(gapped, "test", output)
        ZipInputStream(output.toByteArray().inputStream()).use { zip ->
            assertEquals("doc.kml", zip.nextEntry.name)
            val kml = zip.readBytes().decodeToString()
            assertEquals(2, Regex("<gx:Track>").findAll(kml).count())
            assertFalse(kml.contains("<ov:pause"))
            assertNull(zip.nextEntry)
        }
    }

    @Test fun `route formats do not turn a missing route into another kind of export`() {
        for (format in listOf(WorkoutAutoExportFormat.FIT_WITH_ROUTE, WorkoutAutoExportFormat.GPX, WorkoutAutoExportFormat.KMZ)) {
            val output = ByteArrayOutputStream()
            val attempt = runCatching { format.write(request.copy(routePoints = emptyList()), "test", output) }
            assertTrue(attempt.exceptionOrNull() is IllegalArgumentException)
            assertEquals(0, output.size())
        }
    }

    @Test fun `edits and imported or foreign file requests cannot opt into the recording hook`() {
        assertTrue(shouldAutoExportRecording(true, null, request))
        assertFalse(shouldAutoExportRecording(false, null, request))
        assertFalse(shouldAutoExportRecording(true, "existing", request))
        assertFalse(shouldAutoExportRecording(true, null, request.copy(importKey = "imported")))
        assertFalse(shouldAutoExportRecording(true, null, request.copy(isReviewedFile = true)))
        assertFalse(shouldAutoExportRecording(true, null, request.copy(source = ActivityRecordSource.WATCH)))
        assertFalse(shouldAutoExportRecording(true, null, request.copy(source = ActivityRecordSource.FILE)))
    }

    private fun fit(format: WorkoutAutoExportFormat): ByteArray = ByteArrayOutputStream().use {
        format.write(request, "test", it)
        it.toByteArray()
    }

    private fun point(seconds: Long, lat: Double) = ExerciseRoutePoint(start.plusSeconds(seconds), lat, 34.5678, null, null, null)
}
