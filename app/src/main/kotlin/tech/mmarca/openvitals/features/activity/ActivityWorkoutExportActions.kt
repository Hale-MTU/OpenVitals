package tech.mmarca.openvitals.features.activity

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.geo.RouteGap

internal class ActivityWorkoutExportActions(
    val save: (ActivityWorkoutExportFormat) -> Unit,
    val share: (ActivityWorkoutExportFormat) -> Unit,
)

@Composable
internal fun rememberActivityWorkoutExportActions(
    workout: ExerciseData?,
    workoutSeries: ActivityWorkoutSeries,
    hideEndpoints: Boolean,
    routeGapsStillAvailable: suspend (ExerciseData, List<RouteGap>) -> Boolean,
): ActivityWorkoutExportActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestWorkout by rememberUpdatedState(workout)
    val latestSeries by rememberUpdatedState(workoutSeries)
    var pendingWorkout by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPrivate by rememberSaveable { mutableStateOf(false) }
    fun showWorkoutExportFailure() {
        Toast.makeText(
            context,
            R.string.activity_workout_export_failed,
            Toast.LENGTH_LONG,
        ).show()
    }
    fun saveWorkoutExport(format: ActivityWorkoutExportFormat, destination: Uri?) {
        val currentWorkout = latestWorkout?.takeIf { it.id == pendingWorkout }
        val trim = pendingPrivate
        pendingWorkout = null
        if (destination == null) return
        if (currentWorkout == null) {
            showWorkoutExportFailure()
            return
        }
        val series = latestSeries
        scope.launch {
            if (!routeGapsStillAvailable(currentWorkout, series.routeGaps)) {
                showWorkoutExportFailure()
                return@launch
            }
            context.saveActivityWorkoutExport(
                workout = currentWorkout,
                series = series,
                format = format,
                destination = destination,
                hideEndpoints = trim,
            )
                .onSuccess {
                    Toast.makeText(
                        context,
                        R.string.activity_workout_export_saved,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                .onFailure { showWorkoutExportFailure() }
        }
    }
    val saveTcxWorkout = rememberLauncherForActivityResult(
        contract = CreateLocalWorkoutDocument(ActivityWorkoutExportFormat.TCX.mimeType),
    ) { uri -> saveWorkoutExport(ActivityWorkoutExportFormat.TCX, uri) }
    val saveCsvWorkout = rememberLauncherForActivityResult(
        contract = CreateLocalWorkoutDocument(ActivityWorkoutExportFormat.CSV.mimeType),
    ) { uri -> saveWorkoutExport(ActivityWorkoutExportFormat.CSV, uri) }
    val saveFitWorkout = rememberLauncherForActivityResult(
        contract = CreateLocalWorkoutDocument(ActivityWorkoutExportFormat.FIT.mimeType),
    ) { uri -> saveWorkoutExport(ActivityWorkoutExportFormat.FIT, uri) }
    val saveFitWithRouteWorkout = rememberLauncherForActivityResult(
        contract = CreateLocalWorkoutDocument(ActivityWorkoutExportFormat.FIT_WITH_ROUTE.mimeType),
    ) { uri -> saveWorkoutExport(ActivityWorkoutExportFormat.FIT_WITH_ROUTE, uri) }
    fun launchWorkoutExport(format: ActivityWorkoutExportFormat) {
        val currentWorkout = latestWorkout ?: return
        if (pendingWorkout != null) return
        pendingWorkout = currentWorkout.id
        pendingPrivate = hideEndpoints && format == ActivityWorkoutExportFormat.FIT_WITH_ROUTE
        val fileName = currentWorkout.workoutExportFileName(format, pendingPrivate)
        when (format) {
            ActivityWorkoutExportFormat.TCX -> saveTcxWorkout.launch(fileName)
            ActivityWorkoutExportFormat.CSV -> saveCsvWorkout.launch(fileName)
            ActivityWorkoutExportFormat.FIT -> saveFitWorkout.launch(fileName)
            ActivityWorkoutExportFormat.FIT_WITH_ROUTE -> saveFitWithRouteWorkout.launch(fileName)
        }
    }
    fun shareWorkout(format: ActivityWorkoutExportFormat) {
        val currentWorkout = latestWorkout ?: return
        val series = latestSeries
        val trim = hideEndpoints && format == ActivityWorkoutExportFormat.FIT_WITH_ROUTE
        scope.launch {
            val shared = routeGapsStillAvailable(currentWorkout, series.routeGaps) &&
                context.shareActivityWorkout(currentWorkout, series, format, trim).isSuccess
            if (!shared) Toast.makeText(context, R.string.activity_workout_share_failed, Toast.LENGTH_LONG).show()
        }
    }
    return ActivityWorkoutExportActions(::launchWorkoutExport, ::shareWorkout)
}
