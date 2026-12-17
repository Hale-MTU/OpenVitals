package tech.mmarca.openvitals.features.activity

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.ExerciseSegment
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.openvitals.data.repository.MaxMarkerPhotoBytes
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.RouteFileParser
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.markerPhotoEntryName

class ActivityRouteExportTest {

    @Test fun `kmz export writes parseable route with metadata`() {
        val points = listOf(
            routePoint("2026-05-26T08:30:00Z", latitude = 59.0000, longitude = 24.0000, altitude = 10.0),
            routePoint("2026-05-26T08:31:00Z", latitude = 59.0010, longitude = 24.0020, altitude = 18.0),
        )
        val workout = workout(
            title = "Morning run",
            notes = "Easy commute",
            points = points,
        )
        val output = ByteArrayOutputStream()

        writeActivityRouteKmz(workout, points, output)

        val parsed = RouteFileParser.parseFile(output.toByteArray(), fileName = "morning-run.kmz")
        assertEquals("Morning run", parsed.name)
        assertEquals("Easy commute", parsed.description)
        assertEquals(points.size, parsed.points.size)
        assertEquals(points.first().time, parsed.startTime)
        assertEquals(points.last().time, parsed.endTime)
        assertEquals(8.0, parsed.elevationGainedMeters, 0.001)
    }

    @Test fun `standalone kml round trips without an archive`() {
        val points = listOf(
            routePoint("2026-05-26T08:30:00Z", 59.0, 24.0, 10.0),
            routePoint("2026-05-26T08:31:00Z", 59.001, 24.002, 18.0),
        )
        val output = ByteArrayOutputStream()
        writeActivityRouteExport(workout("Afternoon walk", "A & B", points), ActivityRouteExportFormat.KML, output)

        val parsed = RouteFileParser.parseFile(output.toByteArray(), "walk.kml")
        assertEquals("Afternoon walk", parsed.name)
        assertEquals("A & B", parsed.description)
        assertEquals(points, parsed.points)
    }

    @Test fun `gpx export writes parseable route with metadata`() {
        val points = listOf(
            routePoint("2026-05-26T08:30:00Z", latitude = 59.0000, longitude = 24.0000, altitude = 10.0),
            routePoint("2026-05-26T08:31:30Z", latitude = 59.0010, longitude = 24.0020, altitude = 18.0),
        )
        val workout = workout(
            title = "Morning run",
            notes = "Easy commute",
            points = points,
        )
        val output = ByteArrayOutputStream()

        writeActivityRouteGpx(workout, points, output, serializer = recordingXmlSerializer())

        val gpx = output.toString(Charsets.UTF_8.name())
        assertTrue(gpx.contains("""creator="OpenVitals""""))
        // Instant.toString drops the zero fraction: no `.000Z` anywhere.
        assertFalse(gpx.contains(".000Z"))
        assertTrue(gpx.contains("<time>2026-05-26T08:30:00Z</time>"))
        val parsed = RouteFileParser.parse(gpx, fileName = "morning-run.gpx")
        assertEquals("Morning run", parsed.name)
        assertEquals("Easy commute", parsed.description)
        assertEquals(points.size, parsed.points.size)
        assertEquals(points.first().time, parsed.startTime)
        assertEquals(points.last().time, parsed.endTime)
    }

    @Test fun `gpx and kmz keep the post-pause points in a separate noninterpolated track segment`() {
        val points = listOf(
            routePoint("2026-05-26T08:30:00Z", 0.0, 0.0, null),
            routePoint("2026-05-26T08:31:00Z", 0.001, 0.0, null),
            routePoint("2026-05-26T08:35:00Z", 0.02, 0.0, null),
            routePoint("2026-05-26T08:36:00Z", 0.021, 0.0, null),
        )
        val workout = workout(title = null, notes = null, points = points).copy(segments = listOf(
            ExerciseSegmentData(points[1].time.plusSeconds(1), points[2].time, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, 0),
        ))
        val gpx = ByteArrayOutputStream()
        writeActivityRouteGpx(workout, points, gpx, serializer = recordingXmlSerializer())
        assertEquals(2, Regex("<trkseg>").findAll(gpx.toString(Charsets.UTF_8.name())).count())
        val kmz = ByteArrayOutputStream()
        val marker = photoMarker()
        val photo = byteArrayOf(1, 2, 3)
        writeActivityRouteKmz(workout, points, kmz, listOf(marker)) { photo }
        val entries = unzip(kmz.toByteArray())
        val kml = entries.getValue("doc.kml").decodeToString()
        assertTrue(kml.contains("<gx:MultiTrack><gx:interpolate>0</gx:interpolate>"))
        assertEquals(2, Regex("<gx:Track>").findAll(kml).count())
        assertArrayEquals(photo, entries.getValue(markerPhotoEntryName(requireNotNull(marker.photoId))))
        val restored = RouteFileParser.parseFile(kmz.toByteArray())
        assertEquals(listOf(marker), restored.markers)
        assertArrayEquals(photo, restored.kmzPhotoEntries.getValue(requireNotNull(marker.photoId)))
        assertEquals(1, restored.routeGaps.size)
    }

    @Test fun `kmz escapes markup in title and notes`() {
        val points = listOf(
            routePoint("2026-05-26T08:30:00Z", latitude = 59.0, longitude = 24.0, altitude = 1.0),
            routePoint("2026-05-26T08:31:00Z", latitude = 59.001, longitude = 24.002, altitude = 2.0),
        )
        val workout = workout(
            title = """Run <with> "friends" & family""",
            notes = "it's <fine>",
            points = points,
        )
        val output = ByteArrayOutputStream()

        writeActivityRouteKmz(workout, points, output)

        val parsed = RouteFileParser.parseFile(output.toByteArray(), fileName = "run.kmz")
        assertEquals("""Run <with> "friends" & family""", parsed.name)
        assertEquals("it's <fine>", parsed.description)
    }

    @Test fun `kmz round trips text marker identity and only opted in photo entries`() {
        val marker = photoMarker()
        val bytes = byteArrayOf(1, 2, 3)
        val archive = markerKmz(marker) { id ->
            assertEquals(marker.photoId, id)
            bytes
        }
        val entries = unzip(archive)
        val photoPath = markerPhotoEntryName(requireNotNull(marker.photoId))
        assertEquals(setOf("doc.kml", photoPath), entries.keys)
        val kml = entries.getValue("doc.kml").decodeToString()
        assertTrue(kml.contains("&lt;img src=&quot;$photoPath&quot;&gt;"))
        assertFalse(kml.contains("&lt;img src=&quot;https://example.invalid"))
        val restored = RouteFileParser.parseFile(archive)
        assertEquals(listOf(marker), restored.markers)
        assertArrayEquals(bytes, restored.kmzPhotoEntries.getValue(marker.photoId!!))

        val withoutPhotos = markerKmz(marker)
        assertEquals(setOf("doc.kml"), unzip(withoutPhotos).keys)
        assertEquals(listOf(marker.copy(photoId = null)), RouteFileParser.parseFile(withoutPhotos).markers)
    }

    @Test fun `kmz retains markers but never resolves remote or traversing photo references`() {
        val marker = photoMarker()
        val photoPath = markerPhotoEntryName(requireNotNull(marker.photoId))
        val original = unzip(markerKmz(marker) { byteArrayOf(1) }).getValue("doc.kml").decodeToString()
        val references = listOf("../$photoPath", "/$photoPath", "content://private/$photoPath", "https://example.invalid/x.jpg")
        references.forEach { reference ->
            val archive = zip(mapOf("doc.kml" to original.replace(photoPath, reference).toByteArray(), photoPath to byteArrayOf(1)))
            val parsed = RouteFileParser.parseFile(archive)
            assertEquals(listOf(marker.copy(photoId = null)), parsed.markers)
            assertTrue(parsed.kmzPhotoEntries.isEmpty())
        }
    }

    @Test fun `kmz drops oversized image bytes but leaves the marker and its missing reference`() {
        val marker = photoMarker()
        val photoPath = markerPhotoEntryName(requireNotNull(marker.photoId))
        val original = unzip(markerKmz(marker) { byteArrayOf(1) }).getValue("doc.kml")
        val parsed = RouteFileParser.parseFile(zip(mapOf("doc.kml" to original, photoPath to ByteArray(MaxMarkerPhotoBytes + 1))))
        assertEquals(listOf(marker), parsed.markers)
        assertTrue(parsed.kmzPhotoEntries.isEmpty())
    }

    @Test fun `kmz bounds ignored entries and rejects document types`() {
        val marker = photoMarker()
        val doc = unzip(markerKmz(marker)).getValue("doc.kml")
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("doc.kml"))
            zip.write(doc)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("ignored.bin"))
            val block = ByteArray(8192)
            repeat(4_097) { zip.write(block) }
        }
        assertThrows(IllegalArgumentException::class.java) { RouteFileParser.parseFile(output.toByteArray()) }

        val xml = doc.decodeToString().replace("<kml", "<!DOCTYPE kml SYSTEM \"file:///private.xml\"><kml")
        assertThrows(IllegalArgumentException::class.java) {
            RouteFileParser.parseFile(zip(mapOf("doc.kml" to xml.toByteArray())))
        }
    }

    private fun photoMarker() = ActivityRecordingMarker(
        id = "stable-marker",
        time = Instant.parse("2026-05-26T08:30:20Z"),
        latitude = 59.0,
        longitude = 24.0,
        altitudeMeters = 13.0,
        name = "Lookout & lake",
        note = "Literal <img src=\"https://example.invalid\"> & text",
        photoId = "ca9b03e3-8d9a-48c5-b49a-60ce75988447",
    )

    private fun markerKmz(marker: ActivityRecordingMarker, readPhoto: (String) -> ByteArray? = { null }): ByteArray {
        val points = listOf(
            routePoint("2026-05-26T08:30:00Z", 59.0, 24.0, 10.0),
            routePoint("2026-05-26T08:31:00Z", 59.001, 24.002, 18.0),
        )
        val output = ByteArrayOutputStream()
        writeActivityRouteKmz(workout("Workout", null, points), points, output, listOf(marker), readPhoto = readPhoto)
        return output.toByteArray()
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                put(entry.name, zip.readBytes())
            }
        }
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    @Test fun `blank title falls back to activity-route`() {
        val workout = workout(title = "  !!! ", notes = null, points = emptyList())

        assertTrue(
            workout.routeExportFileName(ActivityRouteExportFormat.GPX)
                .startsWith("activity-route-"),
        )
    }

    @Test fun `sorted points require a non-empty route`() {
        // The share path must fail rather than hand another app an empty track.
        val workout = workout(title = null, notes = null, points = emptyList())

        assertThrows(IllegalArgumentException::class.java) {
            workout.sortedRoutePointsForExport()
        }
    }

    @Test fun `sorted points order by time`() {
        val late = routePoint("2026-05-26T08:31:00Z", latitude = 1.0, longitude = 1.0, altitude = null)
        val early = routePoint("2026-05-26T08:30:00Z", latitude = 0.0, longitude = 0.0, altitude = null)
        val workout = workout(title = null, notes = null, points = listOf(late, early))

        assertEquals(listOf(early, late), workout.sortedRoutePointsForExport())
    }

    @Test fun `route export file names use selected format extension`() {
        val workout = workout(
            title = "Morning Run!",
            notes = null,
            points = emptyList(),
        )

        val gpxName = workout.routeExportFileName(ActivityRouteExportFormat.GPX)
        val kmzName = workout.routeExportFileName(ActivityRouteExportFormat.KMZ)

        assertTrue(gpxName.startsWith("morning-run-"))
        assertTrue(gpxName.endsWith(".gpx"))
        assertTrue(kmzName.startsWith("morning-run-"))
        assertTrue(kmzName.endsWith(".kmz"))
    }

    private fun workout(
        title: String?,
        notes: String?,
        points: List<ExerciseRoutePoint>,
    ) = ExerciseData(
        id = "activity-1",
        title = title,
        exerciseType = 56,
        startTime = Instant.parse("2026-05-26T08:30:00Z"),
        endTime = Instant.parse("2026-05-26T09:30:00Z"),
        durationMs = 3_600_000,
        source = "test",
        notes = notes,
        route = ExerciseRouteData(
            status = ExerciseRouteStatus.DATA,
            points = points,
        ),
    )

    private fun routePoint(
        time: String,
        latitude: Double,
        longitude: Double,
        altitude: Double?,
    ) = ExerciseRoutePoint(
        time = Instant.parse(time),
        latitude = latitude,
        longitude = longitude,
        altitudeMeters = altitude,
        horizontalAccuracyMeters = null,
        verticalAccuracyMeters = null,
    )
}
