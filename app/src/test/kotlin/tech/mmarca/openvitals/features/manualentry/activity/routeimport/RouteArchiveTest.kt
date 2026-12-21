package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteArchiveTest {
    private fun archive(vararg names: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            names.forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write("payload".toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test fun matchingFilesInSubfoldersAreStreamedInOrder() = runTest {
        val files = archive(
            "ride.FIT", "runs/one.Gpx", "folder/two.tcx", "track.kml", "track.KMZ",
            "photo.jpg", "__MACOSX/._one.gpx", "other.zip", "../unsafe.gpx", "/outside.fit",
        ).workoutEntries().toList()
        assertEquals(listOf("ride.FIT", "one.Gpx", "two.tcx", "track.kml", "track.KMZ"), files.map { it.name })
        assertTrue(files.all { it.bytes.decodeToString() == "payload" })
    }

    @Test fun ignoredFilesCountTowardTheBudget() {
        val archive = archive("ignored.txt", "ride.fit")
        val size = runCatching { archive.forEachRouteEntry(maxExpanded = 10, accept = { it.endsWith(".fit") }) {} }
        val count = runCatching { archive.forEachRouteEntry(maxEntries = 1, accept = { false }) {} }
        assertTrue(size.exceptionOrNull() is IllegalArgumentException)
        assertTrue(count.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun stoppingTheCollectorDoesNotReadTheRestOfTheArchive() = runTest {
        val bytes = archive("one.gpx", *Array(1025) { "$it.fit" })
        assertEquals("one.gpx", bytes.workoutEntries().take(1).toList().single().name)
        val invalid = runCatching { archive("ignored.txt").workoutEntries().toList() }
        assertTrue(invalid.exceptionOrNull() is IllegalArgumentException)
    }
}
