package tech.mmarca.openvitals.features.manualentry.activity

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.activity.autoexport.WorkoutAutoExporter
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingDraftStore
import tech.mmarca.openvitals.util.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityEntryAutoExportTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private val repo = mockk<ActivityRepository>(relaxed = true)
    private val exporter = mockk<WorkoutAutoExporter>(relaxed = true)
    private val units = ActivityEntryUnits.uniform(UnitSystem.METRIC)

    @Test fun `a successful recording save sends its persisted id and request to export`() = runTest {
        coEvery { repo.writeActivityEntry(any()) } returns "saved-recording"
        val vm = recordingViewModel()
        vm.addEntry(units)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.saveCompleted)
        coVerify(exactly = 1) { exporter.capture("saved-recording", match { it.title == "Synthetic recording" }) }
    }

    @Test fun `clearing the view model while export is suspended does not restore a saved draft`() = runTest {
        coEvery { repo.writeActivityEntry(any()) } returns "saved-recording"
        val captureStarted = CompletableDeferred<Unit>()
        val captureCancelled = CompletableDeferred<Unit>()
        coEvery { exporter.capture("saved-recording", any()) } coAnswers {
            captureStarted.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                captureCancelled.complete(Unit)
            }
        }
        val draft = ActivityRecordingDraftStore()
        val store = ViewModelStore()
        val factory = viewModelFactory { initializer { recordingViewModel(draft) } }
        val vm = ViewModelProvider(store, factory)[ActivityEntryViewModel::class.java]

        vm.addEntry(units)
        captureStarted.await()
        assertNull(draft.restore())
        assertFalse(vm.uiState.value.saveCompleted)
        store.clear()
        advanceUntilIdle()

        assertTrue(captureCancelled.isCompleted)
        assertNull(draft.restore())
    }

    @Test fun `a failed recording save does not queue an export`() = runTest {
        coEvery { repo.writeActivityEntry(any()) } throws IllegalStateException("Write failed")
        val vm = recordingViewModel()
        vm.addEntry(units)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.saveCompleted)
        coVerify(exactly = 0) { exporter.capture(any(), any()) }
    }

    @Test fun `discarding a recording does not queue an export`() = runTest {
        val vm = recordingViewModel()
        vm.discardRecordingDraft()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isRecordingDraft)
        coVerify(exactly = 0) { repo.writeActivityEntry(any()) }
        coVerify(exactly = 0) { exporter.capture(any(), any()) }
    }

    private fun recordingViewModel(draft: ActivityRecordingDraftStore = ActivityRecordingDraftStore()): ActivityEntryViewModel {
        coEvery { repo.hasActivityWritePermission(any<ActivityWriteRequest>()) } returns true
        draft.store(ActivityEntryUiState(
            mode = ActivityEntryMode.MANUAL,
            titleText = "Synthetic recording",
            startDateText = "2026-05-26",
            startTimeText = "08:00",
            isRecordingDraft = true,
        ))
        return ActivityEntryViewModel(repository = repo, recordingDraftStore = draft, workoutAutoExporter = exporter)
    }
}
