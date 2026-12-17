package tech.mmarca.openvitals.features.activity

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.LayoutMetrics

internal class ActivityRouteExportActions(val save: (ActivityRouteExportFormat) -> Unit, val share: (ActivityRouteExportFormat) -> Unit)

@Composable
internal fun rememberActivityRouteExportActions(
    workout: ExerciseData?,
    markers: List<ActivityRecordingMarker>,
    routeGaps: List<RouteGap>,
    hideEndpoints: Boolean,
    routeGapsStillAvailable: suspend (ExerciseData, List<RouteGap>) -> Boolean,
): ActivityRouteExportActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestWorkout by rememberUpdatedState(workout)
    val latestMarkers by rememberUpdatedState(markers)
    val latestGaps by rememberUpdatedState(routeGaps)
    var pendingWorkout by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPrivate by rememberSaveable { mutableStateOf(false) }
    var pendingPhotos by rememberSaveable { mutableStateOf(false) }
    var photoChoiceFor by rememberSaveable { mutableStateOf<RouteExportAction?>(null) }

    fun save(format: ActivityRouteExportFormat, destination: Uri?) {
        val current = latestWorkout?.takeIf { it.id == pendingWorkout }
        val trim = pendingPrivate
        val photos = pendingPhotos
        pendingWorkout = null
        if (destination == null) return
        if (current == null) {
            Toast.makeText(context, R.string.activity_route_export_failed, Toast.LENGTH_LONG).show()
            return
        }
        val gaps = latestGaps
        val chosenMarkers = latestMarkers
        scope.launch {
            val saved = routeGapsStillAvailable(current, gaps) &&
                context.saveActivityRouteExport(current, format, destination, chosenMarkers, photos, gaps, trim).isSuccess
            val message = if (saved) R.string.activity_route_export_saved else R.string.activity_route_export_failed
            Toast.makeText(context, message, if (saved) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
        }
    }
    val gpx = rememberLauncherForActivityResult(CreateLocalWorkoutDocument(ActivityRouteExportFormat.GPX.mimeType)) { save(ActivityRouteExportFormat.GPX, it) }
    val kml = rememberLauncherForActivityResult(CreateLocalWorkoutDocument(ActivityRouteExportFormat.KML.mimeType)) { save(ActivityRouteExportFormat.KML, it) }
    val kmz = rememberLauncherForActivityResult(CreateLocalWorkoutDocument(ActivityRouteExportFormat.KMZ.mimeType)) { save(ActivityRouteExportFormat.KMZ, it) }
    fun perform(format: ActivityRouteExportFormat, action: RouteExportAction, includePhotos: Boolean = false) {
        val current = latestWorkout ?: return
        val trim = hideEndpoints
        when (action) {
            RouteExportAction.Save -> {
                if (pendingWorkout != null) return
                pendingWorkout = current.id
                pendingPrivate = trim
                pendingPhotos = includePhotos
                val picker = when (format) {
                    ActivityRouteExportFormat.GPX -> gpx
                    ActivityRouteExportFormat.KML -> kml
                    ActivityRouteExportFormat.KMZ -> kmz
                }
                picker.launch(current.routeExportFileName(format, trim))
            }
            RouteExportAction.Share -> {
                val gaps = latestGaps
                val chosenMarkers = latestMarkers
                scope.launch {
                    val shared = routeGapsStillAvailable(current, gaps) &&
                        context.shareActivityRoute(current, format, chosenMarkers, includePhotos, gaps, trim).isSuccess
                    if (!shared) Toast.makeText(context, R.string.activity_route_share_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    fun start(format: ActivityRouteExportFormat, action: RouteExportAction) {
        if (format == ActivityRouteExportFormat.KMZ && !hideEndpoints && latestMarkers.any { it.photoId != null }) {
            photoChoiceFor = action
        } else perform(format, action)
    }
    photoChoiceFor?.let { action ->
        KmzPhotoChoice(onDismiss = { photoChoiceFor = null }) { includePhotos ->
            photoChoiceFor = null
            perform(ActivityRouteExportFormat.KMZ, action, includePhotos)
        }
    }
    return ActivityRouteExportActions({ start(it, RouteExportAction.Save) }, { start(it, RouteExportAction.Share) })
}

@Composable
private fun KmzPhotoChoice(onDismiss: () -> Unit, onChoice: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.activity_marker_photo_export_title)) },
        text = { Text(stringResource(R.string.activity_marker_photo_export_description)) },
        confirmButton = {
            OpenVitalsTextButton(onClick = { onChoice(true) }, modifier = Modifier.heightIn(min = LayoutMetrics.minTouchTarget)) {
                Text(stringResource(R.string.activity_marker_photo_export_include))
            }
        },
        dismissButton = {
            OpenVitalsTextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = LayoutMetrics.minTouchTarget)) {
                Text(stringResource(R.string.action_cancel))
            }
            OpenVitalsTextButton(onClick = { onChoice(false) }, modifier = Modifier.heightIn(min = LayoutMetrics.minTouchTarget)) {
                Text(stringResource(R.string.activity_marker_photo_export_exclude))
            }
        },
    )
}

private enum class RouteExportAction { Save, Share }
