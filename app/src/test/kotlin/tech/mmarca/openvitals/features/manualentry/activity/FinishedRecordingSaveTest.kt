package tech.mmarca.openvitals.features.manualentry.activity

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tech.mmarca.openvitals.data.repository.ActivityMarkerRepository
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.domain.preferences.UnitSystem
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

    @Test fun `restored partial recording retries markers under the same client ID`() = runTest {
        val start = Instant.parse("2026-05-26T08:00:00Z")
        val end = start.plusSeconds(120)
        val preferences = FakeSharedPreferences().apply { edit().putLong(KeyFinishedAt, end.toEpochMilli()).commit() }
        val context = mockk<Context>()
        every { context.filesDir } returns temporaryFolder.root
        every { context.getSharedPreferences(any(), any()) } returns preferences
        val markerStore = mockk<ActivityMarkerRepository>(relaxed = true)
        val recorder = mockk<ActivityRecordingController>(relaxed = true)
        val type = DefaultActivityEntryTypes.first()
        every { recorder.state } returns MutableStateFlow(ActivityRecordingState())
        every { recorder.finishedRecording() } returns ActivityRecordingSnapshot(
            exerciseType = type.exerciseType, activityTypeId = type.id, recordingKind = ActivityRecordingKind.TIMED,
            startTime = start, endTime = end, points = emptyList(), pauseIntervals = emptyList(),
            distanceMeters = 0.0, elevationGainedMeters = 0.0,
        )
        coEvery { repo.hasActivityWritePermission(any<ActivityWriteRequest>()) } returns true
        var writtenClientId: String? = null
        coEvery { repo.writeActivityEntry(any()) } coAnswers {
            writtenClientId = firstArg<ActivityWriteRequest>().recordingSessionClientId
            "saved-recording"
        }
        every { markerStore.setMarkersForActivity(any(), any()) } throws IllegalStateException("I/O")
        fun viewModel(draft: ActivityRecordingDraftStore) = ActivityEntryViewModel(
            repository = repo, activityRecorder = recorder, recordingDraftStore = draft,
            markerRepository = markerStore, finishedRecordingStore = ActivityRecordingStore(context),
            clock = Clock.fixed(start, ZoneId.of("UTC")),
        )

        val draft = ActivityRecordingDraftStore()
        val first = viewModel(draft)
        first.addEntry(units)
        first.uiState.first { it.entryError == ActivityEntryError.WRITE_FAILED }
        val stableId = checkNotNull(writtenClientId)
        assertEquals("saved-recording", viewModel(draft).uiState.value.editRecordId)

        every { markerStore.setMarkersForActivity(stableId, any()) } returns Unit
        val restored = viewModel(ActivityRecordingDraftStore())
        assertEquals("saved-recording", restored.uiState.value.editRecordId)
        restored.addEntry(units)
        restored.uiState.first { it.saveCompleted }
        coVerify(exactly = 1) { repo.writeActivityEntry(any()) }
        coVerify(exactly = 1) {
            repo.updateActivityEntry("saved-recording", match { it.recordingSessionClientId == writtenClientId })
        }
        coVerify(exactly = 2) { markerStore.setMarkersForActivity(stableId, any()) }
        // Simulate the process dying before the recorder's final preference clear reached disk.
        assertFalse(viewModel(ActivityRecordingDraftStore()).uiState.value.isRecordingDraft)
    }
}
