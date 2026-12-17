package tech.mmarca.openvitals.features.activity.autoexport

import android.content.ContentResolver
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkoutExportJournalTest {
    @Test fun consentCheckpointsAndPayloadSurviveReopeningUntilDisabled() = withJournal { directory ->
        val journal = WorkoutExportJournal(directory)
        assertFalse(journal.read().enabled)
        val id = workoutExportId("saved-recording")
        val folder = "content://com.android.externalstorage.documents/tree/primary%3AWorkouts"
        val queued = PendingWorkoutExport(id, folder, WorkoutAutoExportFormat.FIT_WITH_ROUTE, 0L)
        val state = WorkoutExportState(enabled = true, folder = folder, pending = listOf(queued), hideEndpoints = true)
        val bytes = byteArrayOf(1, 2, 3)
        journal.write(state)
        journal.stage(id, 3) { it.write(bytes) }
        val checkpoint = state.withJob(queued.copy(publishing = true))
        journal.write(checkpoint)

        val reopened = WorkoutExportJournal(directory)
        assertEquals(checkpoint, reopened.read())
        assertArrayEquals(bytes, reopened.payload(id).readBytes())

        reopened.write(WorkoutExportState())
        reopened.removeOrphanPayloads(reopened.read())
        assertFalse(reopened.payload(id).exists())
        assertFalse(reopened.read().enabled)
    }

    @Test fun disablingDoesNotTouchAReplacedPartialFromALegacyJournal() = withJournal { directory ->
        val journalDir = File(directory, "workout_auto_export")
        val journal = WorkoutExportJournal(journalDir)
        val id = workoutExportId("saved-recording")
        val folderName = directory.name
        val folder = "content://com.android.externalstorage.documents/tree/primary%3A$folderName"
        val queued = PendingWorkoutExport(id, folder, WorkoutAutoExportFormat.FIT_WITH_ROUTE, 0L)
        journal.write(WorkoutExportState(enabled = true, folder = folder, pending = listOf(queued)))
        journal.stage(id, 3) { it.write(byteArrayOf(1, 2, 3)) }

        val substitute = File(directory, "openvitals-workout-$id.part")
        val bytes = byteArrayOf(7, 8, 9)
        substitute.writeBytes(bytes)
        val stateFile = File(journalDir, "journal.json")
        val legacy = JSONObject(stateFile.readText()).apply { remove("hideEndpoints") }
        legacy.getJSONArray("pending").getJSONObject(0).put("partialId", "primary:$folderName/${substitute.name}")
        stateFile.writeText(legacy.toString())

        val target = InstrumentationRegistry.getInstrumentation().targetContext
        var resolverUses = 0
        val context = object : ContextWrapper(target) {
            override fun getNoBackupFilesDir(): File = directory
            override fun getContentResolver(): ContentResolver {
                resolverUses++
                return super.getContentResolver()
            }
        }
        runBlocking { WorkoutAutoExporter(context).setEnabled(false) }

        // Only grant release may acquire a resolver; even looking up the former partial is unsafe.
        assertEquals(1, resolverUses)
        assertArrayEquals(bytes, substitute.readBytes())
        assertFalse(journal.payload(id).exists())
        assertEquals(WorkoutExportState(), journal.read())
    }

    @Test fun exceedingThePrivateStagingLimitDoesNotLeaveAUsablePayload() = withJournal { directory ->
        val journal = WorkoutExportJournal(directory)
        journal.write(WorkoutExportState())
        val id = workoutExportId("too-large")
        val attempt = runCatching { journal.stage(id, 2) { it.write(byteArrayOf(1, 2, 3)) } }

        assertTrue(attempt.exceptionOrNull() is IOException)
        assertFalse(journal.payload(id).exists())
        assertFalse(directory.listFiles().orEmpty().any { it.extension == "tmp" })
    }

    private fun withJournal(block: (File) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(context.noBackupFilesDir.toPath(), "workout-export-test").toFile()
        try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}
