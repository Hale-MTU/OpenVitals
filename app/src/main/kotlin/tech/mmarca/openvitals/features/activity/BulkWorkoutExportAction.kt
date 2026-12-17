package tech.mmarca.openvitals.features.activity

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.resolve
import tech.mmarca.openvitals.features.activity.autoexport.WorkoutAutoExportFormat
import tech.mmarca.openvitals.features.activity.autoexport.workoutExportFolderPicker
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
internal fun BulkWorkoutExportAction(
    workouts: List<ExerciseData>,
    dates: DateTimeFormatterProvider,
    viewModel: BulkWorkoutExportViewModel = hiltViewModel(),
) {
    var show by rememberSaveable { mutableStateOf(false) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        viewModel.onFolderPicked(result.data?.data?.takeIf { result.resultCode == android.app.Activity.RESULT_OK })
    }
    OpenVitalsOutlinedButton(
        onClick = { show = true },
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs),
    ) { Text(stringResource(R.string.workout_bulk_export_title)) }
    if (show) BulkWorkoutExportDialog(workouts, dates, state, onDismiss = { show = false }) { request ->
        if (viewModel.prepare(request)) picker.launch(workoutExportFolderPicker())
    }
}

@Composable
private fun BulkWorkoutExportDialog(
    workouts: List<ExerciseData>,
    dates: DateTimeFormatterProvider,
    state: BulkWorkoutExportState,
    onDismiss: () -> Unit,
    onExport: (BulkWorkoutExportRequest) -> Unit,
) {
    var all by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var format by rememberSaveable { mutableStateOf(WorkoutAutoExportFormat.FIT) }
    var hideEndpoints by rememberSaveable { mutableStateOf(false) }
    var zip by rememberSaveable { mutableStateOf(false) }
    val selection = if (all) null else workouts.map { it.id }.filter { it in selected }
    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text(stringResource(R.string.workout_bulk_export_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.workout_bulk_export_body))
                WorkoutOutputCheck(stringResource(R.string.workout_bulk_export_all), all, { all = it }, !state.busy)
                if (!all && workouts.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 170.dp)) {
                    items(workouts, key = { it.id }) { workout ->
                        val date = dates.mediumDateTime().format(workout.startTime.atZone(ZoneId.systemDefault()))
                        val title = workout.title?.takeIf { it.isNotBlank() } ?: exerciseTypeLabel(workout.exerciseType)
                        WorkoutOutputCheck("$title — $date", workout.id in selected, { include ->
                            selected = if (include) selected + workout.id else selected - workout.id
                        }, !state.busy)
                    }
                }
                BulkWorkoutFormatMenu(format, !state.busy) { format = it }
                if (format.includesRoute) WorkoutPrivacyOption(hideEndpoints, { hideEndpoints = it }, !state.busy)
                if (format == WorkoutAutoExportFormat.GPX) {
                    WorkoutOutputCheck(stringResource(R.string.workout_bulk_export_zip), zip, { zip = it }, !state.busy)
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.result?.let { Text(stringResource(R.string.workout_bulk_export_result, it.saved, it.skipped, it.failed)) }
                state.error.resolve()?.let { Text(it) }
            }
        },
        confirmButton = {
            OpenVitalsTextButton(enabled = !state.busy && (all || !selection.isNullOrEmpty()), onClick = {
                onExport(BulkWorkoutExportRequest(selection, format, hideEndpoints, zip && format == WorkoutAutoExportFormat.GPX))
            }) { Text(stringResource(R.string.workout_auto_export_choose_folder)) }
        },
        dismissButton = {
            OpenVitalsTextButton(onClick = onDismiss, enabled = !state.busy) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@Composable
private fun BulkWorkoutFormatMenu(format: WorkoutAutoExportFormat, enabled: Boolean, onSelect: (WorkoutAutoExportFormat) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OpenVitalsOutlinedButton(onClick = { expanded = true }, enabled = enabled) {
            Text(stringResource(format.labelRes, format.label))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            WorkoutAutoExportFormat.entries.forEach { choice ->
                DropdownMenuItem(text = { Text(stringResource(choice.labelRes, choice.label)) }, onClick = {
                    expanded = false
                    onSelect(choice)
                })
            }
        }
    }
}
