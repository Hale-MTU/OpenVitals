package tech.mmarca.openvitals.features.activity.autoexport

import android.app.Activity
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.activity.WorkoutPrivacyOption
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
internal fun WorkoutAutoExportSettingsCard(
    modifier: Modifier = Modifier,
    viewModel: WorkoutAutoExportSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val action by viewModel.action.collectAsStateWithLifecycle()
    var pickerInFlight by rememberSaveable { mutableStateOf(false) }
    var regrantJob by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (pickerInFlight && result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { viewModel.onFolderPicked(it, regrantJob) }
        }
        pickerInFlight = false
        regrantJob = null
    }
    val chooseFolder: (String?) -> Unit = { job ->
        if (!pickerInFlight && !action.busy) {
            regrantJob = job
            pickerInFlight = true
            picker.launch(workoutExportFolderPicker())
        }
    }
    val controlsEnabled = !action.busy && !pickerInFlight

    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(LayoutMetrics.cardPadding),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                stringResource(R.string.workout_auto_export_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            ExportDescription(stringResource(R.string.workout_auto_export_body))
            val current = state
            if (current != null) {
                ExportFormatMenu(current.format, controlsEnabled, viewModel::setFormat)
                if (current.format.includesRoute) {
                    WorkoutPrivacyOption(current.hideEndpoints, viewModel::setHideEndpoints, controlsEnabled && current.pending.isEmpty())
                    if (current.pending.isNotEmpty()) ExportDescription(stringResource(R.string.workout_auto_export_privacy_pending))
                }
                current.folder?.let { ExportFolder(it) }
                OutlinedButton(onClick = { chooseFolder(null) }, enabled = controlsEnabled) {
                    Text(stringResource(R.string.workout_auto_export_choose_folder))
                }
                ExportToggle(current, controlsEnabled, viewModel::setEnabled)
                if (current.enabled) {
                    ExportDescription(stringResource(R.string.workout_auto_export_enabled_body))
                    if (current.lastResult != WorkoutExportStatus.QUEUED) current.lastResult?.let { ExportStatus(it) }
                    current.pending.forEach { job ->
                        HorizontalDivider()
                        PendingExportActions(job, controlsEnabled, chooseFolder, viewModel::retry)
                    }
                }
            }
            action.errorRes?.let { ExportStatusText(it, error = true) }
        }
    }
}

@Composable
private fun ExportFormatMenu(
    format: WorkoutAutoExportFormat,
    enabled: Boolean,
    onSelect: (WorkoutAutoExportFormat) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled) {
            Text(stringResource(format.labelRes, format.label))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            WorkoutAutoExportFormat.entries.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(stringResource(choice.labelRes, choice.label)) },
                    onClick = {
                        expanded = false
                        onSelect(choice)
                    },
                    modifier = Modifier.semantics { selected = choice == format },
                )
            }
        }
    }
}

@Composable
private fun ExportToggle(state: WorkoutExportState, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val canToggle = enabled && (state.enabled || state.folder != null)
    Row(
        modifier = Modifier.fillMaxWidth()
            .minimumInteractiveComponentSize()
            .toggleable(value = state.enabled, enabled = canToggle, role = Role.Switch, onValueChange = onToggle),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.workout_auto_export_toggle),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = state.enabled, enabled = canToggle, onCheckedChange = null)
    }
}

@Composable
private fun PendingExportActions(
    job: PendingWorkoutExport,
    enabled: Boolean,
    chooseFolder: (String) -> Unit,
    retry: (String) -> Unit,
) {
    Text(
        DateUtils.formatDateTime(LocalContext.current, job.recordedAtMillis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME),
        style = MaterialTheme.typography.titleSmall,
    )
    ExportDescription(stringResource(job.format.labelRes, job.format.label))
    ExportFolder(job.folder)
    ExportStatus(job.status)
    if (job.status == WorkoutExportStatus.FOLDER_UNAVAILABLE) {
        TextButton(onClick = { chooseFolder(job.id) }, enabled = enabled) {
            Text(stringResource(R.string.workout_auto_export_reselect_folder))
        }
    }
    if (job.status != WorkoutExportStatus.QUEUED) {
        TextButton(onClick = { retry(job.id) }, enabled = enabled) {
            Text(stringResource(R.string.workout_auto_export_retry))
        }
    }
}

@Composable
private fun ExportFolder(folder: String) {
    ExportDescription(stringResource(R.string.workout_auto_export_folder, folder.workoutExportFolderName()))
}

@Composable
private fun ExportDescription(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ExportStatus(status: WorkoutExportStatus) {
    val label = when (status) {
        WorkoutExportStatus.QUEUED -> R.string.workout_auto_export_queued
        WorkoutExportStatus.EXPORTED -> R.string.workout_auto_export_exported
        WorkoutExportStatus.NO_ROUTE -> R.string.workout_auto_export_no_route
        WorkoutExportStatus.CAPTURE_FAILED -> R.string.workout_auto_export_capture_failed
        WorkoutExportStatus.FOLDER_UNAVAILABLE -> R.string.workout_auto_export_folder_unavailable
        WorkoutExportStatus.WRITE_FAILED -> R.string.workout_auto_export_write_failed
        WorkoutExportStatus.CONFLICT -> R.string.workout_auto_export_conflict
    }
    ExportStatusText(label, error = status != WorkoutExportStatus.QUEUED && status != WorkoutExportStatus.EXPORTED)
}

@Composable
private fun ExportStatusText(label: Int, error: Boolean) {
    Text(
        stringResource(label),
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
