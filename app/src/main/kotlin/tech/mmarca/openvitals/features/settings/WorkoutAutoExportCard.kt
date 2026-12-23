package tech.mmarca.openvitals.features.settings

import android.content.ActivityNotFoundException
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.health.connect.client.permission.HealthPermission
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.features.activity.ReadWorkoutsPermission
import tech.mmarca.openvitals.features.activity.WorkoutAutoExport
import tech.mmarca.openvitals.features.activity.WorkoutAutoExportResult
import tech.mmarca.openvitals.features.activity.WorkoutAutoExportState
import tech.mmarca.openvitals.features.activity.WorkoutFileFormat
import tech.mmarca.openvitals.healthconnect.HealthConnectManager
import tech.mmarca.openvitals.ui.components.InlineGrantPrompt
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OptionDropdown
import tech.mmarca.openvitals.ui.components.rememberHealthConnectPermissionLauncher
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

@HiltViewModel
internal class WorkoutAutoExportViewModel @Inject constructor(
    private val export: WorkoutAutoExport,
    private val healthConnect: HealthConnectManager,
) : ViewModel() {
    val state = export.state
    private val _missingGrants = MutableStateFlow(emptySet<String>())
    val missingGrants: StateFlow<Set<String>> = _missingGrants.asStateFlow()

    /** On resume too: a grant can change in Android's settings. */
    fun refreshGrants() {
        viewModelScope.launch {
            _missingGrants.value = runCatchingCancellable {
                buildSet {
                    if (!healthConnect.hasPermission(ReadWorkoutsPermission)) add(ReadWorkoutsPermission)
                    if (healthConnect.isBackgroundReadGrantMissing()) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
                }
            }.getOrDefault(emptySet())
        }
    }

    fun chooseFolder(tree: Uri) = export.chooseFolder(tree)
    fun turnOff() = export.turnOff()
    fun setFormat(format: WorkoutFileFormat) = export.setFormat(format)
}

@Composable
internal fun WorkoutAutoExportCard(
    modifier: Modifier = Modifier,
    viewModel: WorkoutAutoExportViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val missingGrants by viewModel.missingGrants.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshGrants() }
    val grantLauncher = rememberHealthConnectPermissionLauncher(onResult = viewModel::refreshGrants)
    val noFolderPicker = stringResource(R.string.screen_error_feature_unavailable)
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree?.let(viewModel::chooseFolder)
    }
    WorkoutAutoExportCard(
        state = state,
        needsGrant = missingGrants.isNotEmpty(),
        onGrant = { grantLauncher.launch(missingGrants) },
        onChooseFolder = {
            try {
                folderPicker.launch(null)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, noFolderPicker, Toast.LENGTH_LONG).show()
            }
        },
        onTurnOff = viewModel::turnOff,
        onFormatChange = viewModel::setFormat,
        modifier = modifier,
    )
}

/** The switch opens the folder picker: the export is on once there is a folder. */
@Composable
internal fun WorkoutAutoExportCard(
    state: WorkoutAutoExportState,
    needsGrant: Boolean,
    onGrant: () -> Unit,
    onChooseFolder: () -> Unit,
    onTurnOff: () -> Unit,
    onFormatChange: (WorkoutFileFormat) -> Unit,
    modifier: Modifier = Modifier,
) {
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(LayoutMetrics.cardPadding),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            SettingsSwitchRow(
                title = stringResource(R.string.workout_auto_export_title),
                body = stringResource(R.string.workout_auto_export_body),
                checked = state.folder != null,
                onCheckedChange = { on -> if (on) onChooseFolder() else onTurnOff() },
            )
            if (state.folder == null) return@Column
            OptionDropdown(
                label = stringResource(R.string.workout_auto_export_format),
                options = WorkoutFileFormat.entries,
                selected = state.format,
                optionText = { format -> stringResource(format.labelRes, format.label) },
                enabled = true,
                allowNone = false,
                onSelect = { format -> format?.let(onFormatChange) },
            )
            Text(
                text = stringResource(R.string.workout_auto_export_folder, state.folder.folderName()),
                style = MaterialTheme.typography.bodyMedium,
            )
            state.lastResult?.let { result ->
                Text(
                    text = stringResource(when (result) {
                        WorkoutAutoExportResult.SAVED -> R.string.workout_auto_export_saved
                        WorkoutAutoExportResult.NO_ROUTE -> R.string.workout_auto_export_no_route
                        WorkoutAutoExportResult.NO_PERMISSION -> R.string.workout_auto_export_no_permission
                        WorkoutAutoExportResult.IN_BACKGROUND -> R.string.workout_auto_export_in_background
                        WorkoutAutoExportResult.NOT_READ -> R.string.workout_auto_export_not_read
                        WorkoutAutoExportResult.NOT_WRITTEN -> R.string.workout_auto_export_failed
                    }),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (result == WorkoutAutoExportResult.SAVED) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
            if (needsGrant) {
                InlineGrantPrompt(
                    message = stringResource(R.string.workout_auto_export_grant),
                    actionLabel = stringResource(R.string.action_grant_permission),
                    onGrant = onGrant,
                )
            }
            OpenVitalsOutlinedButton(onClick = onChooseFolder) {
                Text(stringResource(R.string.workout_export_choose_folder))
            }
        }
    }
}

/** "Workouts" for a tree id such as "primary:Documents/Workouts". */
private fun String.folderName(): String {
    val id = DocumentsContract.getTreeDocumentId(Uri.parse(this))
    return id.substringAfter(':').substringAfterLast('/').ifEmpty { id.substringBefore(':') }
}
