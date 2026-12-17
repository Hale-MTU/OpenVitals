package tech.mmarca.openvitals.features.manualentry.activity

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingStore

/** Reserve the client ID before writing. A retry after confirmation edits the same row. */
internal suspend fun ActivityRepository.saveWorkoutEntry(
    request: ActivityWriteRequest,
    editRecordId: String?,
    checkpointStore: ActivityRecordingStore?,
    saveExtras: suspend (String) -> Unit,
) = withContext(NonCancellable) {
    val checkpoint = checkpointStore?.let { withContext(Dispatchers.IO) { it.reserveFinishedSave(request.startTime) } }
    val confirmedRequest = request.copy(recordingSessionClientId = checkpoint?.clientId)
    val retryId = if (checkpoint == null) editRecordId else checkpoint.rowId
    val savedId = if (retryId == null) writeActivityEntry(confirmedRequest) else {
        updateActivityEntry(retryId, confirmedRequest)
        retryId
    }
    if (checkpointStore != null && checkpoint != null && checkpoint.rowId != savedId) {
        withContext(Dispatchers.IO) { checkpointStore.confirmFinishedSave(checkpoint.clientId, savedId) }
    }
    // A queued workout can get a different provider row ID later.
    saveExtras(checkpoint?.clientId ?: savedId)
    if (checkpointStore != null && checkpoint != null) {
        withContext(Dispatchers.IO) { checkpointStore.completeFinishedSave(checkpoint.clientId) }
    }
}
