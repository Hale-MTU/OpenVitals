package tech.mmarca.openvitals.features.activity.autoexport

import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkoutExportDeliveryTest {
    @get:Rule val temporary = TemporaryFolder()

    private val job = PendingWorkoutExport(workoutExportId("saved-session"), "local-tree", WorkoutAutoExportFormat.FIT, 0)
    private val content = byteArrayOf(1, 2, 3, 4)

    @Test fun `restart after a lost write acknowledgement verifies the final without writing again`() = runTest {
        val staged = payload()
        val folder = FakeFolder().apply { loseWriteAcknowledgement = true }
        var stored = job
        folder.beforeCreate = { assertTrue(stored.publishing) }

        val first = runCatching { deliverWorkoutExport(stored, staged, folder) { stored = it } }
        assertTrue(first.exceptionOrNull() is WorkoutExportConflict)
        assertTrue(stored.publishing)
        assertArrayEquals(content, folder.files[job.fileName])

        deliverWorkoutExport(stored, staged, folder) { error("No new checkpoint needed") }

        assertEquals(1, folder.creates)
        assertEquals(1, folder.writes)
        assertEquals(setOf(job.fileName), folder.files.keys)
    }

    @Test fun `an interrupted final is never rewritten even if replaced or removed before retry`() = runTest {
        val staged = payload()
        val folder = FakeFolder().apply { outOfSpace = true }
        var stored = job

        val first = runCatching { deliverWorkoutExport(stored, staged, folder) { stored = it } }
        assertTrue(first.exceptionOrNull() is WorkoutExportConflict)
        assertArrayEquals(content.copyOf(1), folder.files[job.fileName])
        folder.outOfSpace = false

        val replacement = byteArrayOf(7, 8, 9, 10)
        for (bytes in listOf(content.copyOf(1), replacement, null)) {
            if (bytes == null) folder.files.remove(job.fileName) else folder.files[job.fileName] = bytes
            val retry = runCatching { deliverWorkoutExport(stored, staged, folder) { error("No second create allowed") } }
            assertTrue(retry.exceptionOrNull() is WorkoutExportConflict)
            assertArrayEquals(bytes, folder.files[job.fileName])
        }
        assertEquals(1, folder.creates)
        assertEquals(1, folder.writes)
    }

    @Test fun `an existing different final is never replaced`() = runTest {
        val staged = payload()
        val existingBytes = byteArrayOf(7, 8)
        val folder = FakeFolder().apply { files[job.fileName] = existingBytes }

        val attempt = runCatching { deliverWorkoutExport(job, staged, folder) { error("No checkpoint expected") } }

        assertTrue(attempt.exceptionOrNull() is WorkoutExportConflict)
        assertArrayEquals(existingBytes, folder.files[job.fileName])
        assertEquals(0, folder.creates)
        assertEquals(0, folder.writes)
    }

    @Test fun `a destination inserted during creation is untouched and a suffixed result is not written`() = runTest {
        val staged = payload()
        val existingBytes = byteArrayOf(7, 8)
        for (suffixOnCollision in listOf(false, true)) {
            val folder = FakeFolder().apply {
                this.suffixOnCollision = suffixOnCollision
                beforeCreate = { files[it] = existingBytes }
            }
            var stored = job

            repeat(2) {
                val attempt = runCatching { deliverWorkoutExport(stored, staged, folder) { stored = it } }
                assertTrue(attempt.exceptionOrNull() is WorkoutExportConflict)
            }

            assertTrue(stored.publishing)
            assertArrayEquals(existingBytes, folder.files[job.fileName])
            assertEquals(if (suffixOnCollision) 2 else 1, folder.files.size)
            assertTrue(folder.files.filterKeys { it != job.fileName }.values.all { it.isEmpty() })
            assertEquals(1, folder.creates)
            assertEquals(0, folder.writes)
        }
    }

    @Test fun `a nonempty substitution before the nontruncating open is not written`() = runTest {
        val staged = payload()
        val replacement = byteArrayOf(7, 8, 9, 10)
        val folder = FakeFolder().apply { beforeWrite = { files[it] = replacement } }

        val attempt = runCatching { deliverWorkoutExport(job, staged, folder) {} }

        assertTrue(attempt.exceptionOrNull() is WorkoutExportConflict)
        assertArrayEquals(replacement, folder.files[job.fileName])
        assertEquals(0, folder.writes)
    }

    @Test fun `folder access lost before creation can be restored and retried`() = runTest {
        val staged = payload()
        val folder = FakeFolder().apply { hasAccess = false }
        var stored = job

        val first = runCatching { deliverWorkoutExport(stored, staged, folder) { stored = it } }
        assertTrue(first.exceptionOrNull() is WorkoutExportFolderUnavailable)
        assertFalse(stored.publishing)

        folder.hasAccess = true
        deliverWorkoutExport(stored, staged, folder) { stored = it }

        assertArrayEquals(content, folder.files[job.fileName])
        assertEquals(1, folder.creates)
        assertEquals(1, folder.writes)
    }

    @Test fun `manual folder export never replaces an existing empty file`() {
        val staged = payload()
        val folder = FakeFolder().apply { files["export.gpx"] = byteArrayOf() }

        val attempt = runCatching { folder.publishFreshWorkoutFile("export.gpx", staged) }

        assertTrue(attempt.exceptionOrNull() is WorkoutExportConflict)
        assertArrayEquals(byteArrayOf(), folder.files["export.gpx"])
        assertEquals(0, folder.creates)
        assertEquals(0, folder.writes)
    }

    private fun payload(): File = temporary.newFile().apply { writeBytes(content) }

    private class FakeFolder : WorkoutExportFolder {
        val files = mutableMapOf<String, ByteArray>()
        var creates = 0
        var writes = 0
        var hasAccess = true
        var loseWriteAcknowledgement = false
        var outOfSpace = false
        var suffixOnCollision = false
        var beforeCreate: (String) -> Unit = {}
        var beforeWrite: (String) -> Unit = {}

        override fun find(name: String): String? {
            if (!hasAccess) throw WorkoutExportFolderUnavailable()
            return name.takeIf { it in files }
        }

        override fun createFinal(name: String): String {
            creates++
            beforeCreate(name)
            val created = if (name in files && suffixOnCollision) "${name.substringBeforeLast('.')} (1).fit" else name
            if (created in files) throw IOException()
            files[created] = byteArrayOf()
            return created
        }

        override fun writeFreshFinal(id: String, payload: File) {
            beforeWrite(id)
            if (files[id]?.isEmpty() != true) throw WorkoutExportConflict()
            writes++
            val bytes = payload.readBytes()
            files[id] = if (outOfSpace) bytes.copyOf(1) else bytes
            if (outOfSpace || loseWriteAcknowledgement) throw IOException()
        }

        override fun matches(id: String, payload: File): Boolean = checkNotNull(files[id]).contentEquals(payload.readBytes())
    }
}
