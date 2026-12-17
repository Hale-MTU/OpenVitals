package tech.mmarca.openvitals.features.activity

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.MaxRouteFileBytes
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.RouteFileParser

class WorkoutGpxArchiveTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `one GPX per workout round trips from the ZIP without extracting by name`() {
        val payload = folder.newFile().apply { writeText(Gpx) }
        val zip = folder.newFile()
        ZipOutputStream(zip.outputStream()).use {
            val writer = WorkoutGpxZip(it)
            writer.write("nested/first.gpx", payload)
            writer.write("second.gpx", payload)
        }
        val directory = folder.newFolder()
        val entries = zip.stageWorkoutGpxEntries(directory)
        assertEquals(listOf("first.gpx", "second.gpx"), entries.map { it.first })
        assertFalse(directory.resolve("nested").exists())
        entries.forEach { (name, file) ->
            val parsed = RouteFileParser.parseGpxFile(file.readBytes(), name)
            assertEquals(2, parsed.points.size)
        }
    }

    @Test fun `a traversal entry rejects the archive`() {
        val zip = folder.newFile()
        ZipOutputStream(zip.outputStream()).use {
            it.putNextEntry(ZipEntry("../unsafe.gpx"))
            it.write(Gpx.toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) { zip.stageWorkoutGpxEntries(folder.newFolder()) }
    }

    @Test fun `actual expanded GPX bytes are bounded even for highly compressed files`() {
        val zip = folder.newFile()
        ZipOutputStream(zip.outputStream()).use { output ->
            output.putNextEntry(ZipEntry("large.gpx"))
            val zeroes = ByteArray(1024)
            repeat(MaxRouteFileBytes / zeroes.size + 1) { output.write(zeroes) }
        }
        assertThrows(IOException::class.java) { zip.stageWorkoutGpxEntries(folder.newFolder()) }
    }

    @Test fun `the central directory entry cap is checked before staging files`() {
        val zip = folder.newFile()
        ZipOutputStream(zip.outputStream()).use { output ->
            repeat(MaxWorkoutZipEntries + 1) { index -> output.putNextEntry(ZipEntry("$index.gpx")) }
        }
        val destination = folder.newFolder()
        assertThrows(IllegalArgumentException::class.java) { zip.stageWorkoutGpxEntries(destination) }
        assertEquals(0, destination.listFiles().orEmpty().size)
    }

    private companion object {
        const val Gpx = """<gpx version="1.1"><trk><trkseg>
            <trkpt lat="1.0" lon="2.0"><time>2026-05-01T09:00:00Z</time></trkpt>
            <trkpt lat="1.1" lon="2.1"><time>2026-05-01T09:00:05Z</time></trkpt>
        </trkseg></trk></gpx>"""
    }
}
