package tech.mmarca.openvitals.features.manualentry.activity

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.verify
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.openvitals.data.repository.ActivityMarkerRepository
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.activity.exportSavedRecording
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingController
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingDraftStore
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingKind
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingSnapshot
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingState
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingStore
import tech.mmarca.openvitals.features.manualentry.activity.recording.KeyFinishedAt
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.openvitals.util.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class FinishedRecordingSaveTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val repo = mockk<ActivityRepository>(relaxed = true)
    private val units = ActivityEntryUnits.uniform(UnitSystem.METRIC)

    private val start = Instant.parse("2026-05-26T08:00:00Z")
    private val end = start.plusSeconds(120)
    private val prefs = FakeSharedPreferences().apply { edit().putLong(KeyFinishedAt, end.toEpochMilli()).commit() }
    private val context by lazy {
        mockk<Context> {
            every { filesDir } returns temporaryFolder.root
            every { getSharedPreferences(any(), any()) } returns prefs
        }
    }
    private val store by lazy { ActivityRecordingStore(context) }
    private val markers = mockk<ActivityMarkerRepository>(relaxed = true)
    private val drafts = ActivityRecordingDraftStore()

    private fun viewModel(
        draft: ActivityRecordingDraftStore = drafts,
        disk: ActivityRecordingStore = store,
    ): ActivityEntryViewModel {
        val recorder = mockk<ActivityRecordingController>(relaxed = true)
        val type = DefaultActivityEntryTypes.first()
        every { recorder.state } returns MutableStateFlow(ActivityRecordingState())
        every { recorder.clearFinishedRecording() } answers { disk.clearFinished() }
        every { recorder.finishedRecording() } returns ActivityRecordingSnapshot(
            exerciseType = type.exerciseType, activityTypeId = type.id, recordingKind = ActivityRecordingKind.TIMED,
            startTime = start, endTime = end, points = emptyList(), pauseIntervals = emptyList(),
            distanceMeters = 0.0, elevationGainedMeters = 0.0,
        )
        coEvery { repo.hasActivityWritePermission(any<ActivityWriteRequest>()) } returns true
        return ActivityEntryViewModel(
            repository = repo, activityRecorder = recorder, recordingDraftStore = draft,
            markerRepository = markers, finishedRecordingStore = disk, clock = Clock.fixed(start, ZoneId.of("UTC")),
        )
    }

    private suspend fun partiallySave(): ActivityEntryViewModel {
        coEvery { repo.writeActivityEntry(match { it.recordingSessionClientId != null }) } returns "saved-row"
        every { markers.setMarkersForActivity("saved-row", any()) } throws IllegalStateException("I/O")
        val vm = viewModel()
        vm.addEntry(units)
        vm.uiState.first { it.entryError == ActivityEntryError.WRITE_FAILED }
        assertFalse(vm.uiState.value.isEditMode)
        assertTrue(vm.uiState.value.isRecordingDraft)
        return vm
    }

    @Test fun `retry after restart updates the existing workout and stores extras by row ID`() = runTest {
        partiallySave()
        coEvery { repo.workoutIds("saved-row", any()) } returns listOf("provider", "saved-row")
        coEvery { repo.loadWorkoutForEdit("provider") } returns ExerciseData(
            id = "provider", title = "Original", notes = "Saved notes", exerciseType = 56,
            startTime = start, endTime = end, durationMs = 120_000, source = "test", isOwnEntry = true,
            activeCaloriesKcal = 25.0,
        )
        val restored = viewModel(ActivityRecordingDraftStore(), ActivityRecordingStore(context))
        val state = restored.uiState.first { !it.isSavingEntry }
        assertFalse(state.isEditMode)
        assertEquals("Original", state.titleText)
        assertEquals("Saved notes", state.notesText)
        assertEquals(25.0, state.activeCaloriesText.toDouble(), 0.0)
        restored.updateTitle("Morning run")
        restored.addEntry(units)
        restored.uiState.first { it.saveCompleted }
        coVerify(exactly = 1) { repo.writeActivityEntry(any()) }
        coVerify(exactly = 1) {
            repo.updateActivityEntry("provider", match { it.recordingSessionClientId == null && it.title == "Morning run" })
        }
        coVerify { markers.setMarkersForActivity("provider", any(), listOf("saved-row")) }
        assertFalse(viewModel().uiState.value.isRecordingDraft)
    }

    @Test fun `a write-only recorder can finish local extras without rewriting blank fields`() = runTest {
        partiallySave()
        coEvery { repo.workoutIds("saved-row", any()) } returns listOf("provider", "saved-row")
        coEvery { repo.loadWorkoutForEdit("provider") } returns null
        val reopened = viewModel(ActivityRecordingDraftStore(), ActivityRecordingStore(context))
        assertTrue(reopened.uiState.first { !it.isSavingEntry }.needsSavedWorkout)
        mockkStatic("tech.mmarca.openvitals.features.activity.WorkoutAutoExportKt") {
            every { any<Context>().exportSavedRecording(any()) } just runs
            reopened.addEntry(units)
            reopened.uiState.first { it.saveCompleted }
            verify(exactly = 1) { any<Context>().exportSavedRecording("provider") }
        }
        coVerify(exactly = 1) { markers.setMarkersForActivity("provider", any(), listOf("saved-row")) }
        coVerify(exactly = 0) { repo.updateActivityEntry(any(), any()) }
        coVerify(exactly = 1) { repo.writeActivityEntry(any()) }
        assertNull(store.pendingFinish)
    }

    @Test fun `a recording is exported once, when its save is complete, and an edited workout never`() = runTest {
        mockkStatic("tech.mmarca.openvitals.features.activity.WorkoutAutoExportKt") {
            every { any<Context>().exportSavedRecording(any()) } just runs
            val vm = partiallySave()
            verify(exactly = 0) { any<Context>().exportSavedRecording(any()) }

            coEvery { repo.workoutIds("saved-row", any()) } returns listOf("provider", "saved-row")
            vm.addEntry(units)
            vm.uiState.first { it.saveCompleted }
            verify(exactly = 1) { any<Context>().exportSavedRecording("provider") }

            val request = ActivityWriteRequest(exerciseType = 56, startTime = start, endTime = end)
            repo.saveWorkoutEntry(request, "provider", null, null, null) { _, _ -> }
            repo.saveWorkoutEntry(request, null, null, null, null) { _, _ -> }
            verify(exactly = 1) { any<Context>().exportSavedRecording(any()) }
        }
    }

    @Test fun `ordinary edit also clears the old client key when the mirror has no alias`() = runTest {
        coEvery { repo.workoutIds("provider", "client") } returns listOf("provider")
        val request = ActivityWriteRequest(exerciseType = 56, startTime = start, endTime = end)
        repo.saveWorkoutEntry(request, "provider", null, null, null, editClientId = "client") { id, oldIds ->
            markers.setMarkersForActivity(id, emptyList(), oldIds)
        }
        coVerify(exactly = 1) { markers.setMarkersForActivity("provider", emptyList(), listOf("client")) }
    }

    @Test fun `discard after a partial save drops only the draft`() = runTest {
        val vm = partiallySave()
        vm.discardRecordingDraft()
        assertNull(store.pendingFinish)
        assertFalse(viewModel().uiState.value.isRecordingDraft)
        coVerify(exactly = 0) { repo.deleteActivityEntry(any()) }
    }

    @Test fun `a deleted workout ends the retry without writing another one`() = runTest {
        val vm = partiallySave()
        coEvery { repo.workoutIds("saved-row", any()) } returns emptyList()
        vm.addEntry(units)
        vm.uiState.first { !it.isSavingEntry }
        assertNull(store.pendingFinish)
        assertFalse(vm.uiState.value.isRecordingDraft)
        coVerify(exactly = 1) { repo.writeActivityEntry(any()) }
        coVerify(exactly = 0) { repo.updateActivityEntry(any(), any()) }
    }

    @Test fun `back and reopen during a write cannot resurrect or resave the draft`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { repo.writeActivityEntry(any()) } coAnswers {
            entered.complete(Unit)
            release.await()
            "saved-row"
        }
        val owner = ViewModelStore()
        val factory = viewModelFactory { initializer { viewModel() } }
        val first = ViewModelProvider(owner, factory)[ActivityEntryViewModel::class.java]
        first.addEntry(units)
        entered.await()
        owner.clear()
        val reopened = viewModel()
        assertTrue(reopened.uiState.value.isSavingEntry)
        reopened.addEntry(units)
        release.complete(Unit)
        reopened.uiState.first { it.saveCompleted }
        assertNull(drafts.restore())
        assertNull(store.pendingFinish)
        assertFalse(viewModel().uiState.value.isRecordingDraft)
        coVerify(exactly = 1) { repo.writeActivityEntry(any()) }
        coVerify(exactly = 0) { repo.updateActivityEntry(any(), any()) }
    }

    @Test fun `Save on a screen left open writes a recording that was discarded on another one`() = runTest {
        coEvery { repo.writeActivityEntry(any()) } returns "saved-row"
        val left = viewModel()
        viewModel().discardRecordingDraft()
        assertNull(store.pendingFinish)
        mockkStatic("tech.mmarca.openvitals.features.activity.WorkoutAutoExportKt") {
            every { any<Context>().exportSavedRecording(any()) } just runs
            left.updateTitle("Morning run")
            left.addEntry(units)
            left.uiState.first { it.saveCompleted }
            verify(exactly = 1) { any<Context>().exportSavedRecording("saved-row") }
        }
        coVerify(exactly = 1) { repo.writeActivityEntry(match { it.title == "Morning run" }) }
        coVerify(exactly = 1) { markers.setMarkersForActivity("saved-row", any()) }
    }

    @Test fun `a discarded recording whose save stops halfway is written over itself on the next try`() = runTest {
        val written = mutableListOf<ActivityWriteRequest>()
        coEvery { repo.writeActivityEntry(capture(written)) } returns "saved-row"
        every { markers.setMarkersForActivity("saved-row", any()) } throws IllegalStateException("I/O") andThen Unit
        val left = viewModel()
        viewModel().discardRecordingDraft()
        left.addEntry(units)
        left.uiState.first { it.entryError == ActivityEntryError.WRITE_FAILED }
        left.addEntry(units)
        left.uiState.first { it.saveCompleted }
        assertEquals(2, written.size)
        assertNotNull(written.first().recordingSessionClientId)
        assertEquals(1, written.map { it.recordingSessionClientId }.distinct().size)
        coVerify(exactly = 2) { markers.setMarkersForActivity("saved-row", any()) }
    }

    @Test fun `Save on a screen left open writes nothing for a recording saved on another one`() = runTest {
        coEvery { repo.writeActivityEntry(any()) } returns "saved-row"
        val left = viewModel()
        val other = viewModel()
        other.addEntry(units)
        other.uiState.first { it.saveCompleted }
        left.addEntry(units)
        left.uiState.first { it.saveCompleted }
        coVerify(exactly = 1) { repo.writeActivityEntry(any()) }
    }

    @Test fun `a workout already written is not written again after its draft is discarded, nor after a restart`() = runTest {
        val left = partiallySave()
        coEvery { repo.workoutIds("saved-row", any()) } returns listOf("saved-row")
        coEvery { repo.loadWorkoutForEdit("saved-row") } returns null
        val restarted = ActivityRecordingStore(context)
        val leftAfterRestart = viewModel(ActivityRecordingDraftStore(), restarted)
        leftAfterRestart.uiState.first { !it.isSavingEntry }
        viewModel().discardRecordingDraft()
        for (screen in listOf(left, leftAfterRestart)) {
            screen.addEntry(units)
            screen.uiState.first { it.saveCompleted }
        }
        coVerify(exactly = 1) { repo.writeActivityEntry(any()) }
    }

    @Test fun `a review that waited for another save stays when the recording was discarded meanwhile`() = runTest {
        viewModel()
        store.saveMutex.lock()
        val waiting = viewModel()
        assertTrue(waiting.uiState.value.isSavingEntry)
        store.clearFinished()
        store.saveMutex.unlock()
        val state = waiting.uiState.first { !it.isSavingEntry }
        assertTrue(state.isRecordingDraft)
        assertFalse(state.saveCompleted)
    }
}
