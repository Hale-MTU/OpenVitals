package tech.mmarca.openvitals.features.manualentry.activity

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.UUID
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.data.repository.MaxMarkerPhotos
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.features.activity.MarkerPhotoPreview
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/** One launcher per entry screen, not per row: scroll, rotation and marker sorting do not retarget results. */
@Composable
internal fun rememberMarkerPhotoEditor(
    markers: List<ActivityRecordingMarker>,
    live: Boolean,
    changes: ActivityEntryMarkerPhotoChanges,
): (String) -> Unit {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val status by changes.status.collectAsStateWithLifecycle()
    var markerId by rememberSaveable { mutableStateOf<String?>(null) }
    var targetLive by rememberSaveable { mutableStateOf(false) }
    var captureId by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var askingCameraPermission by rememberSaveable { mutableStateOf(false) }
    var launchError by rememberSaveable { mutableStateOf<Int?>(null) }
    var allocating by remember { mutableStateOf(false) }
    fun busy() = changes.status.value.busy || allocating || captureId != null || picking || askingCameraPermission
    fun clearError() {
        launchError = null
        changes.reset()
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (picking && uri != null) changes.submit(markerId, targetLive, {
            require(uri.scheme == "content")
            requireNotNull(app.contentResolver.openInputStream(uri))
        })
        picking = false
    }
    val take = rememberLauncherForActivityResult(TakeMarkerPhoto) { accepted ->
        val id = captureId ?: return@rememberLauncherForActivityResult
        changes.submit(markerId.takeIf { accepted }, targetLive, { app.openMarkerPhotoCapture(id) }) {
            app.deleteMarkerPhotoCapture(id)
        }
        captureId = null
    }
    fun launchCamera() {
        if (busy() || markerId == null) return
        allocating = true
        scope.launch {
            val id = UUID.randomUUID().toString()
            var launched = false
            try {
                runCatchingCancellable {
                    app.createMarkerPhotoCapture(id)
                    captureId = id
                    take.launch(app.markerPhotoCaptureUri(id))
                    launched = true
                }.onFailure { launchError = R.string.activity_marker_photo_failed }
            } finally {
                if (!launched) {
                    captureId = null
                    app.deleteMarkerPhotoCapture(id)
                }
                allocating = false
            }
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        askingCameraPermission = false
        if (granted) launchCamera() else launchError = R.string.activity_marker_photo_camera_denied
    }

    val marker = markers.firstOrNull { it.id == markerId && live == targetLive }
    if (marker != null) {
        MarkerPhotoEditor(
            marker = marker,
            busy = status.busy || busy(),
            error = launchError ?: when (status.result) {
                MarkerPhotoChange.Limit -> R.string.activity_marker_photo_limit
                MarkerPhotoChange.Unavailable -> R.string.activity_marker_photo_failed
                else -> null
            },
            onPick = {
                clearError()
                picking = true
                runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    .onFailure {
                        picking = false
                        launchError = R.string.activity_marker_photo_failed
                    }
            },
            onTake = {
                clearError()
                // Android requires this existing barcode-scanner grant when CAMERA is declared.
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    launchCamera()
                } else {
                    askingCameraPermission = true
                    runCatching { cameraPermission.launch(Manifest.permission.CAMERA) }.onFailure {
                        askingCameraPermission = false
                        launchError = R.string.activity_marker_photo_failed
                    }
                }
            },
            onRemove = {
                clearError()
                changes.submit(markerId, targetLive, openImage = null)
            },
            onClose = { markerId = null },
        )
    }
    return { id ->
        if (!busy()) {
            clearError()
            targetLive = live
            markerId = id
        }
    }
}

@Composable
private fun MarkerPhotoEditor(
    marker: ActivityRecordingMarker,
    busy: Boolean,
    error: Int?,
    onPick: () -> Unit,
    onTake: () -> Unit,
    onRemove: () -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(stringResource(R.string.activity_marker_photo_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(marker.name)
                marker.photoId?.let { MarkerPhotoPreview(it) }
                OpenVitalsOutlinedButton(onClick = onPick, enabled = !busy, modifier = PhotoActionModifier) {
                    Text(stringResource(R.string.activity_marker_photo_choose))
                }
                OpenVitalsOutlinedButton(onClick = onTake, enabled = !busy, modifier = PhotoActionModifier) {
                    Text(stringResource(R.string.activity_marker_photo_take))
                }
                if (marker.photoId != null) {
                    OpenVitalsTextButton(onClick = onRemove, enabled = !busy, modifier = PhotoActionModifier) {
                        Text(stringResource(R.string.activity_marker_photo_remove))
                    }
                }
                if (busy || error != null) {
                    val message = when (error) {
                        null -> stringResource(R.string.loading)
                        R.string.activity_marker_photo_limit -> stringResource(error, MaxMarkerPhotos)
                        else -> stringResource(error)
                    }
                    Text(
                        text = message,
                        color = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            OpenVitalsTextButton(onClick = onClose, enabled = !busy, modifier = Modifier.heightIn(min = LayoutMetrics.minTouchTarget)) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
internal fun ActivityEntryMarkerPhotos(state: ActivityEntryUiState, onEditMarkerPhoto: ((String) -> Unit)?) {
    val canEdit = state.isEditMode && state.canSaveEdit && onEditMarkerPhoto != null
    val markers = if (canEdit) state.recordedMarkers else state.recordedMarkers.filter { it.photoId != null }
    if (markers.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            stringResource(R.string.activity_entry_recording_markers_title),
            style = MaterialTheme.typography.titleSmall,
        )
        markers.forEach { marker ->
            Text(marker.name, style = MaterialTheme.typography.bodyMedium)
            if (canEdit && onEditMarkerPhoto != null) {
                OpenVitalsOutlinedButton(
                    onClick = { onEditMarkerPhoto(marker.id) },
                    enabled = !state.isSavingEntry,
                    modifier = PhotoActionModifier,
                ) {
                    val label = if (marker.photoId == null) R.string.activity_marker_photo_add
                    else R.string.activity_marker_photo_title
                    Text(stringResource(label))
                }
            } else {
                marker.photoId?.let { MarkerPhotoPreview(it) }
            }
        }
    }
}

private val PhotoActionModifier = Modifier.fillMaxWidth().heightIn(min = LayoutMetrics.minTouchTarget)
