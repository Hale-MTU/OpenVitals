package tech.mmarca.openvitals.features.backup

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.format.Formatter
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import tech.mmarca.openvitals.ui.theme.Spacing
import java.text.DateFormat
import java.util.Date
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.devicesync.DeviceSyncBanner
import tech.mmarca.openvitals.features.devicesync.DeviceSyncBottomButton
import tech.mmarca.openvitals.features.devicesync.DeviceSyncCancelButton
import tech.mmarca.openvitals.features.devicesync.DeviceSyncCategory
import tech.mmarca.openvitals.features.devicesync.DeviceSyncHero
import tech.mmarca.openvitals.features.devicesync.labelRes

/** Export: the password, twice, the warning that it cannot be recovered, and whether files go in. */
@Composable
internal fun BackupExportPasswordStep(
    state: BackupUiState,
    onSetIncludeData: (Boolean) -> Unit,
    onSetIncludeSettings: (Boolean) -> Unit,
    onSetIncludeFiles: (Boolean) -> Unit,
    onChooseLocation: (password: String) -> Unit,
    onCancel: () -> Unit,
) {
    // Plain remember: a password is not written into the saved instance state.
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val longEnough = password.length >= BackupFormat.MinPasswordLength
    val same = password == repeated

    DeviceSyncHero(
        icon = Icons.Outlined.Lock,
        title = stringResource(R.string.backup_export_heading),
        body = stringResource(R.string.backup_password_warning),
    )
    BackupPasswordField(
        value = password,
        onValueChange = { password = it },
        label = stringResource(R.string.backup_password_label),
        error = if (password.isNotEmpty() && !longEnough) {
            stringResource(R.string.backup_password_too_short, BackupFormat.MinPasswordLength)
        } else {
            null
        },
    )
    BackupPasswordField(
        value = repeated,
        onValueChange = { repeated = it },
        label = stringResource(R.string.backup_password_repeat_label),
        error = if (repeated.isNotEmpty() && !same) stringResource(R.string.backup_password_mismatch) else null,
    )
    BackupCheckboxRow(
        checked = state.includeData,
        onCheckedChange = onSetIncludeData,
        title = stringResource(R.string.backup_include_data_title),
        body = stringResource(R.string.backup_include_data_body),
    )
    BackupCheckboxRow(
        checked = state.includeSettings,
        onCheckedChange = onSetIncludeSettings,
        title = stringResource(R.string.backup_include_settings_title),
        body = stringResource(R.string.backup_include_settings_body),
    )
    BackupCheckboxRow(
        checked = state.includeFiles,
        onCheckedChange = onSetIncludeFiles,
        title = stringResource(
            R.string.device_sync_category_files,
            Formatter.formatShortFileSize(LocalContext.current, state.heldFileBytes),
        ),
        body = stringResource(R.string.backup_files_note),
    )
    state.error?.let { DeviceSyncBanner(backupErrorText(it), isError = true) }
    DeviceSyncBottomButton(
        label = stringResource(R.string.backup_choose_location),
        enabled = longEnough && same && (state.includeData || state.includeSettings || state.includeFiles),
        onClick = { onChooseLocation(password) },
    )
    DeviceSyncCancelButton(onCancel)
}

/** Restore: the password of the file just picked. */
@Composable
internal fun BackupRestorePasswordStep(
    state: BackupUiState,
    onOpen: (password: String) -> Unit,
    onCancel: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    DeviceSyncHero(
        icon = Icons.Outlined.Lock,
        title = stringResource(R.string.backup_restore_password_heading),
        body = stringResource(R.string.backup_restore_password_body),
    )
    BackupPasswordField(
        value = password,
        onValueChange = { password = it },
        label = stringResource(R.string.backup_password_label),
        error = null,
    )
    state.error?.let { DeviceSyncBanner(backupErrorText(it), isError = true) }
    DeviceSyncBottomButton(
        label = stringResource(R.string.backup_open_action),
        enabled = password.isNotEmpty(),
        onClick = { onOpen(password) },
    )
    DeviceSyncCancelButton(onCancel)
}

/** Restore: what the opened file holds and what this phone will not take, before anything is written. */
@Composable
internal fun BackupPreviewStep(
    state: BackupUiState,
    onSetRestoreData: (Boolean) -> Unit,
    onSetRestoreSettings: (Boolean) -> Unit,
    onSetOverwrite: (Boolean) -> Unit,
    onRestore: () -> Unit,
    onGrant: () -> Unit,
    onCancel: () -> Unit,
) {
    val preview = state.preview ?: return
    val locale = LocalConfiguration.current.locales[0]
    val savedOn = remember(preview.createdAtMillis, locale) {
        DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(preview.createdAtMillis))
    }
    DeviceSyncHero(
        icon = Icons.Outlined.Inventory2,
        title = stringResource(R.string.backup_preview_heading),
        body = stringResource(R.string.backup_preview_meta, savedOn, preview.appVersionName),
    )
    preview.rows.forEach { row ->
        BackupLabelValueRow(
            label = backupRowLabel(row),
            value = "${row.count}",
            note = if (row.skipped > 0) stringResource(R.string.backup_preview_skipped, row.skipped) else null,
        )
    }
    if (state.accessMissing && preview.rows.any { it.skipped > 0 && it.category != null }) BackupAccessPrompt(onGrant)
    // A file with both lets the user take one and leave the other.
    if (preview.hasData && preview.hasSettings) {
        BackupCheckboxRow(
            checked = state.restoreData,
            onCheckedChange = onSetRestoreData,
            title = stringResource(R.string.backup_include_data_title),
            body = stringResource(R.string.backup_restore_data_body),
        )
        BackupCheckboxRow(
            checked = state.restoreSettings,
            onCheckedChange = onSetRestoreSettings,
            title = stringResource(R.string.backup_include_settings_title),
            body = stringResource(R.string.backup_restore_settings_body),
        )
    } else if (preview.hasSettings) {
        BackupNote(stringResource(R.string.backup_restore_settings_body))
    }
    BackupNote(stringResource(R.string.backup_preview_merge_note))
    BackupCheckboxRow(
        checked = state.overwriteExisting,
        onCheckedChange = onSetOverwrite,
        title = stringResource(R.string.device_sync_rewrite_title),
        body = stringResource(R.string.backup_overwrite_body),
    )
    state.error?.let { DeviceSyncBanner(backupErrorText(it), isError = true) }
    DeviceSyncBottomButton(
        label = stringResource(R.string.backup_restore_start),
        enabled = preview.rows.any { row -> row.count > row.skipped && if (row.isSettings) state.restoreSettings else state.restoreData },
        onClick = onRestore,
    )
    DeviceSyncCancelButton(onCancel)
}

@Composable
internal fun backupRowLabel(row: BackupCategoryRow): String = when (row.category) {
    null -> if (row.isSettings) stringResource(R.string.backup_include_settings_title) else stringResource(R.string.backup_preview_unknown)
    DeviceSyncCategory.FILES -> stringResource(R.string.backup_category_files)
    else -> stringResource(row.category.labelRes())
}

@Composable
internal fun BackupLabelValueRow(label: String, value: String, note: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            if (note != null) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(text = value, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun BackupCheckboxRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    body: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * A password field: masked, with no suggestions or learning from the keyboard. It declares no
 * autofill content type, so no password manager is offered the backup's password.
 */
@Composable
private fun BackupPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
    )
}

/**
 * Keeps the screen out of screenshots, screen recordings and the recents thumbnail while a
 * password is on it. A flag someone else set is left as it was.
 */
@Composable
internal fun BackupSecureWindow() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        val setHere = window != null && window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0
        if (setHere) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (setHere) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
