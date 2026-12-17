package tech.mmarca.openvitals.features.manualentry.activity

import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.data.repository.ActivityMarkerRepository
import tech.mmarca.openvitals.data.repository.MaxMarkerPhotos
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingController

internal enum class MarkerPhotoChange { Changed, Limit, Unavailable }

internal data class MarkerPhotoEditStatus(val busy: Boolean = false, val result: MarkerPhotoChange? = null)

internal class ActivityEntryMarkerPhotoChanges(
    private val scope: CoroutineScope,
    private val store: ActivityMarkerRepository?,
    private val recorder: ActivityRecordingController?,
    private val entry: MutableStateFlow<ActivityEntryUiState>,
    private val editLoaded: Deferred<Unit>?,
) {
    private val _status = MutableStateFlow(MarkerPhotoEditStatus())
    val status = _status.asStateFlow()

    fun reset() {
        if (!_status.value.busy) _status.value = MarkerPhotoEditStatus()
    }

    fun submit(
        markerId: String?,
        live: Boolean,
        openImage: (() -> InputStream)?,
        cleanup: suspend () -> Unit = {},
    ) {
        val targetId = markerId?.takeUnless { _status.value.busy }
        if (targetId != null) _status.value = MarkerPhotoEditStatus(busy = true)
        // Enter the cleanup owner before the result callback drops its saved capture ID.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var result: MarkerPhotoChange? = null
            try {
                if (targetId != null) {
                    if (!live) editLoaded?.await()
                    result = change(targetId, live, openImage)
                }
            } finally {
                try {
                    cleanup()
                } finally {
                    if (targetId != null) _status.value = MarkerPhotoEditStatus(result = result)
                }
            }
        }
    }

    private suspend fun change(
        markerId: String,
        live: Boolean,
        openImage: (() -> InputStream)?,
    ): MarkerPhotoChange {
        val store = store ?: return MarkerPhotoChange.Unavailable
        fun editableMarkers() = if (live) recorder?.state?.value?.takeIf { it.isActive }?.markers.orEmpty()
        else entry.value.takeIf { it.isEditMode && it.canSaveEdit && !it.isSavingEntry }?.recordedMarkers.orEmpty()
        val markers = editableMarkers()
        val marker = markers.firstOrNull { it.id == markerId } ?: return MarkerPhotoChange.Unavailable
        if (openImage != null && marker.photoId == null && markers.count { it.photoId != null } >= MaxMarkerPhotos) {
            return MarkerPhotoChange.Limit
        }
        val photoId = openImage?.let {
            runCatchingCancellable { store.retainPhoto(it) }.getOrElse { return MarkerPhotoChange.Unavailable }
        }
        val latest = editableMarkers()
        val applied = when {
            latest.none { it.id == marker.id && it.photoId == marker.photoId } -> false
            live -> recorder?.setMarkerPhoto(markerId, marker.photoId, photoId) == true
            else -> {
                entry.value = entry.value.copy(recordedMarkers = latest.map {
                    if (it.id == markerId) it.copy(photoId = photoId) else it
                })
                true
            }
        }
        if (!applied) photoId?.let { store.discardUnlinkedPhoto(it) }
        else marker.photoId?.let { store.discardUnlinkedPhoto(it, flushRecorder = live) }
        return if (applied) MarkerPhotoChange.Changed else MarkerPhotoChange.Unavailable
    }
}
