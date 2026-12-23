package tech.mmarca.openvitals.features.manualentry.activity

import java.time.Clock
import kotlinx.coroutines.Dispatchers
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingDraftStore
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingStore

/** False means a confirmed workout was deleted. Never recreate it on retry. */
internal suspend fun ActivityRepository.saveWorkoutEntry(
    request: ActivityWriteRequest,
    editRecordId: String?,
    store: ActivityRecordingStore?,
    finishedAt: Long?,
    drafts: ActivityRecordingDraftStore?,
    editClientId: String? = null,
    saveExtras: suspend (String, List<String>) -> Unit,
): Boolean = withContext(NonCancellable) {
    if (store == null) {
        if (editRecordId == null) saveExtras(writeActivityEntry(request), emptyList()) else {
            val keys = (workoutIds(editRecordId, editClientId).ifEmpty { listOf(editRecordId) } + listOfNotNull(editClientId)).distinct()
            updateActivityEntry(editRecordId, request)
            saveExtras(keys.first(), keys.drop(1))
        }
        return@withContext true
    }

    // A second screen can open before the first screen's write finishes.
    store.saveMutex.withLock {
        val finish = checkNotNull(finishedAt)
        val checkpoint = withContext(Dispatchers.IO) { store.reserveFinishedSave(request.startTime, finish) }
        if (checkpoint == null) {
            if (!store.isWritten(finish)) saveDroppedRecording(request, store, finish, saveExtras)
            return@withLock true
        }
        val clientId = checkpoint.clientId
        val rowId = checkpoint.rowId
        val keys = if (rowId == null) {
            val id = writeActivityEntry(request.copy(recordingSessionClientId = clientId))
            store.markWritten(finish)
            if (!withContext(Dispatchers.IO) { store.confirmFinishedSave(clientId, id) }) return@withLock true
            listOf(id)
        } else {
            val ids = workoutIds(rowId, clientId)
            ids.firstOrNull()?.let { current ->
                if (current != rowId && !withContext(Dispatchers.IO) { store.confirmFinishedSave(clientId, current) }) {
                    return@withLock true
                }
                updateActivityEntry(current, request)
            }
            ids
        }
        keys.firstOrNull()?.let { saveExtras(it, keys.drop(1)) }
        val completed = withContext(Dispatchers.IO) {
            // Only a completed save: a retry comes through here again and would export a second file.
            store.completeFinishedSave(clientId).also { if (it) keys.firstOrNull()?.let(store::exportSaved) }
        }
        if (completed && store.pendingFinish == null) drafts?.clear()
        keys.isNotEmpty()
    }
}

/**
 * The store let go of the recording without a save, as when it was discarded on another screen. The form
 * still holds all of it, and Save was tapped last. The ID follows from the recording, so a save that
 * stops halfway writes over itself on the next try.
 */
private suspend fun ActivityRepository.saveDroppedRecording(
    request: ActivityWriteRequest,
    store: ActivityRecordingStore,
    finishedAt: Long,
    saveExtras: suspend (String, List<String>) -> Unit,
) {
    val id = writeActivityEntry(request.copy(recordingSessionClientId = "openvitals_activity_recording_$finishedAt"))
    saveExtras(id, emptyList())
    store.markWritten(finishedAt)
    store.exportSaved(id)
}

/** The recorder file lacks the fields typed before Save. Recover those from the confirmed row. */
internal suspend fun ActivityRepository.resumeRecordingSave(
    draft: ActivityEntryUiState,
    store: ActivityRecordingStore,
    units: ActivityEntryUnits,
    clock: Clock,
    drafts: ActivityRecordingDraftStore?,
    finishExtras: ((String, List<String>) -> Unit)? = null,
): ActivityEntryUiState = store.saveMutex.withLock {
    if (store.pendingFinish != draft.recordingFinishedAt) {
        // Dropped without a save, the recording is in the form alone, which stays for Save.
        val written = draft.recordingFinishedAt?.let(store::isWritten) == true
        return@withLock if (written) ActivityEntryUiState(saveCompleted = true) else draft.copy(isSavingEntry = false)
    }
    val checkpoint = store.confirmedSave()
    if (!draft.needsSavedWorkout || checkpoint?.rowId == null) return@withLock draft.copy(isSavingEntry = false)
    runCatchingCancellable {
        val ids = workoutIds(checkpoint.rowId, checkpoint.clientId)
        val id = ids.firstOrNull()
        if (id == null) {
            withContext(Dispatchers.IO) { store.completeFinishedSave(checkpoint.clientId) }
            drafts?.clear()
            return@runCatchingCancellable ActivityEntryUiState(detailError = ScreenError.NotFound)
        }
        // Saving local extras needs neither a new write nor read access to the workout.
        if (finishExtras != null) {
            finishExtras(id, ids.drop(1))
            // Together: leaving the screen in between would complete the save and lose its export.
            withContext(NonCancellable + Dispatchers.IO) {
                if (store.completeFinishedSave(checkpoint.clientId)) store.exportSaved(id)
            }
            drafts?.clear()
            return@runCatchingCancellable ActivityEntryUiState(saveCompleted = true)
        }
        val saved = loadWorkoutForEdit(id)
        if (saved == null || !saved.isOwnEntry) return@runCatchingCancellable draft.copy(
            isSavingEntry = false, entryError = null, detailError = ScreenError.NotFound,
        )
        saved.toEditState(units, clock, this, draft.canWrite, draft.isCheckingPermission).copy(
            editRecordId = null, isRecordingDraft = true, recordingFinishedAt = draft.recordingFinishedAt,
            recordedMarkers = draft.recordedMarkers, recordedCoMapsSamples = draft.recordedCoMapsSamples,
        ).also { drafts?.store(it) }
    }.getOrElse { draft.copy(isSavingEntry = false, entryError = ActivityEntryError.WRITE_FAILED, detailError = it.toScreenError()) }
}
