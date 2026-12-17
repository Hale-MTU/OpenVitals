package tech.mmarca.openvitals.features.manualentry.activity

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import tech.mmarca.openvitals.data.repository.ActivityMarkerRepository
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker

class ActivityEntryMarkerPhotoChangesTest {
    @Test fun `accepted result keeps its target and cleanup while the saved markers load and retention suspends`() = runTest {
        val markers = mockk<ActivityMarkerRepository>()
        val edit = MutableStateFlow(ActivityEntryUiState(editRecordId = "workout"))
        val load = CompletableDeferred<Unit>()
        val retaining = CompletableDeferred<Unit>()
        val finishRetention = CompletableDeferred<String>()
        val cleaned = CompletableDeferred<Unit>()
        val changes = ActivityEntryMarkerPhotoChanges(this, markers, null, edit, load)
        coEvery { markers.retainPhoto(any()) } coAnswers {
            retaining.complete(Unit)
            finishRetention.await()
        }

        changes.submit("target", live = false, openImage = { byteArrayOf().inputStream() }) { cleaned.complete(Unit) }
        assertFalse(retaining.isCompleted)
        assertFalse(cleaned.isCompleted)
        edit.value = edit.value.copy(editEntryLoaded = true, recordedMarkers = listOf(marker("other"), marker("target")))
        load.complete(Unit)
        retaining.await()
        assertFalse(cleaned.isCompleted)
        finishRetention.complete("retained-photo")

        cleaned.await()
        assertEquals(MarkerPhotoChange.Changed, changes.status.first { !it.busy }.result)
        assertEquals(listOf(null, "retained-photo"), edit.value.recordedMarkers.map { it.photoId })
    }

    @Test fun `restored result for a missing marker still cleans up without opening its image`() = runTest {
        val markers = mockk<ActivityMarkerRepository>()
        val edit = MutableStateFlow(ActivityEntryUiState(editRecordId = "workout"))
        val load = CompletableDeferred<Unit>()
        val cleaned = CompletableDeferred<Unit>()
        val changes = ActivityEntryMarkerPhotoChanges(this, markers, null, edit, load)

        changes.submit("missing", live = false, openImage = { error("Unexpected image read") }) { cleaned.complete(Unit) }
        edit.value = edit.value.copy(editEntryLoaded = true, recordedMarkers = listOf(marker("other")))
        load.complete(Unit)

        cleaned.await()
        assertEquals(MarkerPhotoChange.Unavailable, changes.status.first { !it.busy }.result)
        coVerify(exactly = 0) { markers.retainPhoto(any()) }
    }

    private fun marker(id: String) = ActivityRecordingMarker(id, Instant.EPOCH, 0.0, 0.0, null, id)
}
