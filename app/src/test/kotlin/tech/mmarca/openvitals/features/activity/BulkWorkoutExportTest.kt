package tech.mmarca.openvitals.features.activity

import java.io.IOException
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BulkWorkoutExportTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `a ZIP holds one file per distinct readable route`() = runTest {
        val archives = mutableListOf<String>()
        val result = exportWorkouts(
            listOf("first", "missing", "first", "second"), WorkoutFileFormat.GPX, true, folder.root, "workouts.zip",
            stage = { id, file ->
                file.writeText(id)
                "$id.gpx".takeIf { id != "missing" }
            },
            publish = { mime, name, file ->
                assertEquals("application/zip", mime)
                archives += name
                ZipFile(file).use { zip ->
                    val entries = zip.entries().toList()
                    assertEquals(2, entries.map { it.name }.toSet().size)
                    assertTrue(entries.all { it.name.endsWith(".gpx") && '/' !in it.name })
                    assertEquals(listOf("first", "second"), entries.map { zip.getInputStream(it).bufferedReader().use { r -> r.readText() } })
                }
            },
        )
        assertEquals(BulkWorkoutExportResult(saved = 2, skipped = 1), result)
        assertEquals(1, archives.size)
    }

    @Test fun `files take the workout's own name, and two of one name both keep theirs`() = runTest {
        val published = mutableListOf<String>()
        exportWorkouts(
            listOf("a", "b", "c"), WorkoutFileFormat.CSV, false, folder.root, "workouts.zip",
            stage = { id, file -> file.writeText(id); if (id == "c") "Ride-20260101-0800.csv" else "Run-20260101-0700.csv" },
            publish = { _, name, _ -> published += name },
        )
        assertEquals(listOf("Run-20260101-0700.csv", "Run-20260101-0700 (2).csv", "Ride-20260101-0800.csv"), published)
    }

    @Test fun `two workouts of one name are two entries in a ZIP, not a failed archive`() = runTest {
        val result = exportWorkouts(
            listOf("first", "second"), WorkoutFileFormat.GPX, true, folder.root, "workouts.zip",
            stage = { id, file -> file.writeText(id); "Walk.gpx" },
            publish = { _, name, file ->
                assertEquals("workouts.zip", name)
                ZipFile(file).use { zip -> assertEquals(listOf("Walk.gpx", "Walk (2).gpx"), zip.entries().toList().map { it.name }) }
            },
        )
        assertEquals(BulkWorkoutExportResult(saved = 2), result)
    }

    @Test fun `a malformed workout does not discard other routes in a ZIP`() = runTest {
        val result = exportWorkouts(
            listOf("first", "broken", "last"), WorkoutFileFormat.GPX, true, folder.root, "workouts.zip",
            stage = { id, file ->
                file.writeText(id)
                require(id != "broken")
                "$id.gpx"
            },
            publish = { _, _, file ->
                ZipFile(file).use { zip ->
                    val payloads = zip.entries().toList().map { zip.getInputStream(it).bufferedReader().use { r -> r.readText() } }
                    assertEquals(listOf("first", "last"), payloads)
                }
            },
        )
        assertEquals(BulkWorkoutExportResult(saved = 2, failed = 1), result)
    }

    @Test fun `a missing route and a failed file do not publish an empty archive`() = runTest {
        val result = exportWorkouts(
            listOf("missing", "broken"), WorkoutFileFormat.GPX, true, folder.root, "workouts.zip",
            stage = { id, _ -> if (id == "broken") throw IOException() else null },
            publish = { _, _, _ -> error("Empty archive") },
        )
        assertEquals(BulkWorkoutExportResult(skipped = 1, failed = 1), result)
    }

    @Test fun `failure to write one file counts only that file`() = runTest {
        val result = exportWorkouts(
            listOf("first", "second"), WorkoutFileFormat.CSV, false, folder.root, "workouts.zip",
            stage = { id, file -> file.writeText(id); "$id.csv" },
            publish = { _, _, file -> if (file.readText() == "first") throw IOException() },
        )
        assertEquals(BulkWorkoutExportResult(saved = 1, failed = 1), result)
    }

    @Test fun `a refusal preserves the count of files already published`() = runTest {
        var count = BulkWorkoutExportResult()
        val result = runCatching {
            exportWorkouts(
                listOf("first", "denied", "unreached"), WorkoutFileFormat.CSV, false, folder.root, "workouts.zip",
                stage = { id, file ->
                    if (id == "denied") throw SecurityException()
                    file.writeText(id)
                    "$id.csv"
                },
                publish = { _, _, file -> assertEquals("first", file.readText()) },
                progress = { count = it },
            )
        }
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertEquals(BulkWorkoutExportResult(saved = 1), count)
    }

    @Test fun `permission loss and cancellation stop the batch before publication`() = runTest {
        for (error in listOf(
            SecurityException(),
            IOException(SecurityException()),
            IOException(tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitException(60_000, "wait")),
            CancellationException(),
        )) {
            val result = runCatching {
                exportWorkouts(
                    listOf("one", "two"), WorkoutFileFormat.GPX, true, folder.root, "workouts.zip",
                    stage = { id, file ->
                        if (id == "two") throw error
                        file.writeText(id)
                        "$id.gpx"
                    },
                    publish = { _, _, _ -> error("Partial archive") },
                )
            }
            assertEquals(error, result.exceptionOrNull())
        }
    }
}
