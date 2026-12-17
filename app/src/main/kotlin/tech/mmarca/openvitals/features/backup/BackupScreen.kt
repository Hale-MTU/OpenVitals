package tech.mmarca.openvitals.features.backup

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.ui.theme.Spacing
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.devicesync.DeviceSyncBanner
import tech.mmarca.openvitals.features.devicesync.DeviceSyncBottomButton
import tech.mmarca.openvitals.features.devicesync.DeviceSyncCancelButton
import tech.mmarca.openvitals.features.devicesync.DeviceSyncHero
import tech.mmarca.openvitals.features.devicesync.DeviceSyncStatRow
import tech.mmarca.openvitals.ui.components.InlineGrantPrompt
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.SecureWindow
import tech.mmarca.openvitals.ui.components.rememberHealthConnectPermissionLauncher

/**
 * Settings, Backup: export everything to one password-encrypted file, or restore from one.
 * The system picker chooses the place, so the app needs no storage permission and the file can
 * go to the phone, a card or a USB drive.
 */
@Composable
fun BackupScreen(
    onDone: () -> Unit,
    viewModel: BackupViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // Held between "Choose where to save" and the picker's answer. Not saved with the screen.
    var pendingPassword by remember { mutableStateOf<String?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupFormat.MimeType)) { uri ->
        val password = pendingPassword
        pendingPassword = null
        when {
            uri == null -> Unit
            password != null -> viewModel.export(uri, password)
            // The screen was rebuilt while the picker was open and the password went with it.
            // The picker already made the file: do not leave an empty one behind.
            else -> viewModel.abandonExport(uri)
        }
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.chooseRestoreFile(uri)
    }
    val permissionLauncher = rememberHealthConnectPermissionLauncher(onResult = viewModel::refreshAccess)

    // Back steps out of the flow first, and stops what runs; from the start it leaves.
    BackHandler(enabled = state.step != BackupStep.HOME) { viewModel.reset() }
    if (state.step == BackupStep.EXPORT_PASSWORD || state.step == BackupStep.RESTORE_PASSWORD) SecureWindow()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        when (state.step) {
            BackupStep.HOME -> BackupHomeStep(
                state = state,
                onExport = viewModel::beginExport,
                onRestore = { openLauncher.launch(arrayOf("*/*")) },
                onGrant = { permissionLauncher.launch(viewModel.healthPermissionsToRequest()) },
            )
            BackupStep.EXPORT_PASSWORD -> BackupExportPasswordStep(
                state = state,
                onSetIncludeData = viewModel::setIncludeData,
                onSetIncludeSettings = viewModel::setIncludeSettings,
                onSetIncludeFiles = viewModel::setIncludeFiles,
                onChooseLocation = { password ->
                    pendingPassword = password
                    saveLauncher.launch(viewModel.suggestedFileName())
                },
                onCancel = viewModel::reset,
            )
            BackupStep.RESTORE_PASSWORD -> BackupRestorePasswordStep(
                state = state,
                onOpen = viewModel::openBackup,
                onCancel = viewModel::reset,
            )
            BackupStep.WORKING -> BackupWorkingStep(state = state, onCancel = viewModel::reset)
            BackupStep.RESTORE_PREVIEW -> BackupPreviewStep(
                state = state,
                onSetRestoreData = viewModel::setRestoreData,
                onSetRestoreSettings = viewModel::setRestoreSettings,
                onSetOverwrite = viewModel::setOverwriteExisting,
                onRestore = viewModel::restore,
                onGrant = { permissionLauncher.launch(viewModel.healthPermissionsToRequest()) },
                onCancel = viewModel::reset,
            )
            BackupStep.EXPORT_DONE -> BackupExportDoneStep(state = state, onDone = { viewModel.reset(); onDone() })
            BackupStep.RESTORE_DONE -> BackupRestoreDoneStep(
                state = state,
                onRestart = viewModel::restartApp,
                onDone = { viewModel.reset(); onDone() },
            )
        }
    }
}

@Composable
private fun BackupHomeStep(
    state: BackupUiState,
    onExport: () -> Unit,
    onRestore: () -> Unit,
    onGrant: () -> Unit,
) {
    DeviceSyncHero(
        icon = Icons.Outlined.Lock,
        title = stringResource(R.string.settings_backup_group_title),
        body = stringResource(R.string.backup_home_body),
    )
    if (state.accessMissing) BackupAccessPrompt(onGrant)
    state.error?.let { DeviceSyncBanner(backupErrorText(it), isError = true) }
    DeviceSyncBottomButton(
        label = stringResource(R.string.backup_export_action),
        enabled = state.exportableTypes != null,
        onClick = onExport,
    )
    OpenVitalsOutlinedButton(
        onClick = onRestore,
        enabled = state.availableTypes != null,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg),
    ) {
        Text(stringResource(R.string.backup_restore_action))
    }
}

@Composable
internal fun BackupAccessPrompt(onGrant: () -> Unit) {
    InlineGrantPrompt(
        message = stringResource(R.string.backup_access_missing),
        actionLabel = stringResource(R.string.backup_access_grant),
        onGrant = onGrant,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
    )
}

@Composable
private fun BackupWorkingStep(state: BackupUiState, onCancel: () -> Unit) {
    DeviceSyncHero(
        icon = if (state.task == BackupTask.EXPORTING) Icons.Outlined.Save else Icons.Outlined.Restore,
        title = stringResource(
            when (state.task) {
                BackupTask.EXPORTING -> R.string.backup_working_export
                BackupTask.RESTORING -> R.string.backup_working_restore
                else -> R.string.backup_working_check
            },
        ),
        body = stringResource(R.string.backup_keep_open),
    )
    LinearProgressIndicator(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Spacing.xxl),
    )
    DeviceSyncStatRow(stringResource(R.string.backup_records_label), state.processed)
    DeviceSyncCancelButton(onCancel)
}

@Composable
private fun BackupExportDoneStep(state: BackupUiState, onDone: () -> Unit) {
    DeviceSyncHero(
        icon = Icons.Outlined.TaskAlt,
        title = stringResource(R.string.backup_export_done_heading),
        body = stringResource(R.string.backup_export_done_body),
    )
    state.rows.forEach { row -> DeviceSyncStatRow(backupRowLabel(row), row.count) }
    DeviceSyncBottomButton(label = stringResource(R.string.device_sync_done), onClick = onDone)
}

@Composable
private fun BackupRestoreDoneStep(state: BackupUiState, onRestart: () -> Unit, onDone: () -> Unit) {
    DeviceSyncHero(
        icon = Icons.Outlined.TaskAlt,
        title = stringResource(R.string.backup_restore_done_heading),
        body = stringResource(R.string.backup_preview_merge_note),
    )
    DeviceSyncStatRow(stringResource(R.string.backup_result_added), state.rows.sumOf { it.added })
    DeviceSyncStatRow(stringResource(R.string.backup_result_already_here), state.rows.sumOf { it.alreadyHere })
    val notRestored = state.rows.sumOf { it.notRestored }
    if (notRestored > 0) DeviceSyncStatRow(stringResource(R.string.backup_result_not_restored), notRestored)
    if (state.medicalHeldBack) DeviceSyncBanner(stringResource(R.string.backup_medical_held_back))
    state.rows.filter { it.added > 0 }.forEach { row ->
        BackupLabelValueRow(label = backupRowLabel(row), value = "+${row.added}")
    }
    if (state.settingsRestored) {
        DeviceSyncBanner(stringResource(R.string.backup_settings_restart_note))
        DeviceSyncBottomButton(label = stringResource(R.string.backup_restart_action), onClick = onRestart)
        OpenVitalsOutlinedButton(
            onClick = onDone,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg),
        ) {
            Text(stringResource(R.string.backup_restart_later))
        }
    } else {
        DeviceSyncBottomButton(label = stringResource(R.string.device_sync_done), onClick = onDone)
    }
}

/** The localized, user-facing sentence for an error. */
@Composable
internal fun backupErrorText(error: BackupError): String = stringResource(
    when (error) {
        BackupError.WRITE_FAILED -> R.string.backup_error_write
        BackupError.READ_FAILED -> R.string.backup_error_read
        BackupError.NOT_A_BACKUP -> R.string.backup_error_not_a_backup
        BackupError.NEWER_VERSION -> R.string.backup_error_newer
        BackupError.WRONG_PASSWORD -> R.string.backup_error_wrong_password
        BackupError.DAMAGED -> R.string.backup_error_damaged
        BackupError.RESTORE_STOPPED -> R.string.backup_error_restore
        BackupError.RECORDING_ACTIVE -> R.string.backup_error_recording
    },
)

@Composable
internal fun BackupNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
    )
}
