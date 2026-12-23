package tech.mmarca.openvitals.features.activity

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.WorkManager
import androidx.work.WorkRequest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync
import tech.mmarca.openvitals.data.repository.contract.RecordingPreferences
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.healthconnect.HealthConnectManager
import tech.mmarca.openvitals.util.FakeSharedPreferences

class WorkoutAutoExportTest {
    @get:Rule val cache = TemporaryFolder()

    private val preferences = FakeSharedPreferences()
    private val resolver = mockk<ContentResolver>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)
    private val files = mockk<ActivityWorkoutFitFile>()
    private val recording = mockk<RecordingPreferences>()
    private val healthConnect = mockk<HealthConnectManager>()
    private val mirrorSync = mockk<MirrorSync>()
    private val published = mutableListOf<Pair<String, String>>()
    private val released = mutableListOf<String>()
    private val trees = listOf("content://a", "content://b", "content://c").associateWith { uri ->
        mockk<Uri>().also { every { it.toString() } returns uri }
    }

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>(), any()) } returns 0
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { tree(firstArg()) }
        every { context.contentResolver } returns resolver
        every { resolver.releasePersistableUriPermission(any(), any()) } answers { released += firstArg<Uri>().toString() }
        mockkStatic("tech.mmarca.openvitals.features.activity.WorkoutExportFolderKt")
        every { any<ContentResolver>().writeNewWorkoutFile(any(), any(), any(), any()) } answers {
            published += arg<String>(3) to arg<File>(4).readText()
        }
        every { context.getSharedPreferences(any(), any()) } returns preferences
        every { context.cacheDir } returns cache.root
        every { recording.activityRecordingPreferences() } returns ActivityRecordingPreferences()
        coEvery { healthConnect.hasPermission(ReadWorkoutsPermission) } returns true
        coEvery { healthConnect.readsOtherAppsDataNow() } returns true
        coEvery { healthConnect.readOtherAppsDataUntilNow() } returns true
        coEvery { mirrorSync.pushWorkout(any()) } returns true
        coEvery { mirrorSync.forgetWorkoutTotals(any()) } just runs
    }

    @After fun tearDown() = unmockkAll()

    private fun tree(uri: String) = trees.getValue(uri)

    private fun export() = WorkoutAutoExport(context, files, recording, healthConnect, mirrorSync)

    private suspend fun resultOfExport(): WorkoutAutoExportResult? =
        export().apply { chooseFolder(tree("content://a")); export("run") }.state.value.lastResult

    @Test fun `nothing is read or written until a folder is chosen, nor once it is turned off`() = runTest {
        val export = export()
        export.export("run")
        export.chooseFolder(tree("content://a"))
        export.turnOff()
        export.export("run")

        // files answers nothing: a read would have thrown.
        assertEquals(emptyList<Pair<String, String>>(), published)
        assertEquals(WorkoutAutoExportState(), export.state.value)
        assertEquals(listOf("content://a"), released)
    }

    @Test fun `a saved recording is one file under the name a single export gives it, and leaves no copy behind`() = runTest {
        coEvery { files.write("run", WorkoutFileFormat.GPX, any(), any()) } answers { arg<File>(3).writeText("route"); "morning-run.gpx" }
        val export = export().apply { chooseFolder(tree("content://a")); setFormat(WorkoutFileFormat.GPX) }

        export.export("run")

        assertEquals(listOf("morning-run.gpx" to "route"), published)
        coVerify(exactly = 0) { mirrorSync.forgetWorkoutTotals(any()) }
        assertEquals(emptyList<String>(), cache.root.list().orEmpty().toList())
        // A restarted app shows the same.
        assertEquals(WorkoutAutoExportState("content://a", WorkoutFileFormat.GPX, WorkoutAutoExportResult.SAVED), export().state.value)
    }

    @Test fun `a saved recording is scheduled only with a folder chosen, and never fails the save`() {
        val manager = mockk<WorkManager>(relaxed = true)
        mockkObject(WorkManager.Companion)
        every { WorkManager.getInstance(any()) } returns manager
        context.exportSavedRecording("run")
        verify(exactly = 0) { manager.enqueue(any<WorkRequest>()) }

        export().chooseFolder(tree("content://a"))
        context.exportSavedRecording("run")
        verify(exactly = 1) { manager.enqueue(any<WorkRequest>()) }

        every { WorkManager.getInstance(any()) } throws IllegalStateException()
        context.exportSavedRecording("run")
    }

    @Test fun `a recording without a route and a refused folder each say so`() = runTest {
        val export = export().apply { chooseFolder(tree("content://a")); setFormat(WorkoutFileFormat.KMZ) }
        coEvery { files.write(any(), any(), any(), any()) } returns null
        export.export("treadmill")
        assertEquals(WorkoutAutoExportResult.NO_ROUTE, export.state.value.lastResult)

        coEvery { files.write(any(), any(), any(), any()) } returns "run.kmz"
        every { any<ContentResolver>().writeNewWorkoutFile(any(), any(), any(), any()) } throws IOException()
        export.export("run")
        assertEquals(WorkoutAutoExportResult.NOT_WRITTEN, export.state.value.lastResult)
        assertEquals(emptyList<String>(), cache.root.list().orEmpty().toList())
    }

    @Test fun `without everything a file needs nothing is read, and the card says what it was`() = runTest {
        // files answers nothing: a read would have thrown, and given NOT_READ.
        coEvery { healthConnect.readsOtherAppsDataNow() } returns false
        assertEquals(WorkoutAutoExportResult.IN_BACKGROUND, resultOfExport())

        coEvery { healthConnect.hasPermission(ReadWorkoutsPermission) } returns false
        assertEquals(WorkoutAutoExportResult.NO_PERMISSION, resultOfExport())
        coVerify(exactly = 0) { files.write(any(), any(), any(), any()) }
    }

    @Test fun `a workout Health Connect has not taken yet is not exported with zeros`() = runTest {
        coEvery { mirrorSync.pushWorkout("run") } returns false
        assertEquals(WorkoutAutoExportResult.NOT_READ, resultOfExport())
        coVerify(exactly = 0) { files.write(any(), any(), any(), any()) }
    }

    @Test fun `an app left while the workout is read writes no file, and keeps no totals from it`() = runTest {
        coEvery { healthConnect.readOtherAppsDataUntilNow() } returns false
        coEvery { files.write(any(), any(), any(), any()) } returns "run.fit"
        assertEquals(WorkoutAutoExportResult.IN_BACKGROUND, resultOfExport())
        assertEquals(emptyList<Pair<String, String>>(), published)
        coVerify(exactly = 1) { mirrorSync.forgetWorkoutTotals("run") }

        // The totals come before the samples: they can be there when a later read fails.
        coEvery { files.write(any(), any(), any(), any()) } throws IllegalStateException("Health Connect access is paused")
        assertEquals(WorkoutAutoExportResult.IN_BACKGROUND, resultOfExport())
        coVerify(exactly = 2) { mirrorSync.forgetWorkoutTotals("run") }
    }

    @Test fun `a refused read is not blamed on the folder`() = runTest {
        coEvery { files.write(any(), any(), any(), any()) } throws IllegalStateException("Health Connect access is paused")
        assertEquals(WorkoutAutoExportResult.NOT_READ, resultOfExport())
        coEvery { files.write(any(), any(), any(), any()) } throws IOException(SecurityException())
        assertEquals(WorkoutAutoExportResult.NO_PERMISSION, resultOfExport())
    }

    @Test fun `a new folder gives up the old one, and one Android gives no lasting access to changes nothing`() {
        val export = export()
        export.chooseFolder(tree("content://a"))
        export.chooseFolder(tree("content://b"))
        assertEquals(listOf("content://a"), released)

        every { resolver.takePersistableUriPermission(any(), any()) } throws SecurityException()
        export.chooseFolder(tree("content://c"))
        assertEquals("content://b", export.state.value.folder)
        assertNull(export.state.value.lastResult)
    }
}
