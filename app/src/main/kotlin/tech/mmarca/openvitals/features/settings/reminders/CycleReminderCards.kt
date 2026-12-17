package tech.mmarca.openvitals.features.settings.reminders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import java.time.LocalTime
import tech.mmarca.healthcalculations.model.CycleReminderConfig
import tech.mmarca.healthcalculations.model.CycleReminderVisibility
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.model.PillPlan
import tech.mmarca.openvitals.features.manualentry.ManualEntryPickerButton
import tech.mmarca.openvitals.features.manualentry.ManualEntryTimePickerDialog
import tech.mmarca.openvitals.features.settings.SettingsSwitchRow
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OptionDropdown
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * The three cycle reminders and what they may say, off by default, and the pill reminder while a
 * pill scheme is kept. [onTurnOn] asks for the notification permission first and turns the
 * reminders on once it is there.
 */
@Composable
internal fun CycleRemindersCard(
    config: CycleReminderConfig,
    pill: PillPlan,
    hasNotificationPermission: Boolean,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    editor: CycleReminderEditor,
    onTurnOn: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onSetPillReminder: (Boolean) -> Unit,
    onSetPillReminderTime: (LocalTime) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editingTime by remember { mutableStateOf(false) }
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(LayoutMetrics.cardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(text = stringResource(R.string.cycle_reminders_title), style = MaterialTheme.typography.titleSmall)
            SettingsSwitchRow(
                title = stringResource(R.string.cycle_reminders_master),
                body = stringResource(R.string.cycle_reminders_master_body),
                checked = config.enabled,
                onCheckedChange = { enabled -> if (enabled) onTurnOn() else editor.setCycleRemindersEnabled(false) },
            )
            if ((config.enabled || pill.reminderEnabled) && !hasNotificationPermission) {
                OpenVitalsOutlinedButton(onClick = onRequestNotificationPermission) {
                    Text(stringResource(R.string.action_grant_permission))
                }
            }
            if (config.enabled) {
                CycleReminderDetails(
                    config = config,
                    editor = editor,
                    dateTimeFormatterProvider = dateTimeFormatterProvider,
                    onEditTime = { editingTime = true },
                )
            }
            if (pill.enabled) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PillReminderRows(pill, hasNotificationPermission, dateTimeFormatterProvider, onRequestNotificationPermission, onSetPillReminder, onSetPillReminderTime)
            }
        }
    }
    if (editingTime) {
        ManualEntryTimePickerDialog(
            selectedTime = config.dailyCheckInTime,
            onDismiss = { editingTime = false },
            onConfirm = { time ->
                editingTime = false
                editor.setDailyCheckInTime(time)
            },
        )
    }
}

@Composable
private fun CycleReminderDetails(
    config: CycleReminderConfig,
    editor: CycleReminderEditor,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onEditTime: () -> Unit,
) {
    val checkInTime = dateTimeFormatterProvider.shortTime().format(config.dailyCheckInTime)
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    SettingsSwitchRow(
        title = stringResource(R.string.cycle_reminders_daily_title),
        body = stringResource(R.string.cycle_reminders_daily_body),
        checked = config.dailyCheckInEnabled,
        onCheckedChange = editor::setDailyCheckIn,
    )
    if (config.dailyCheckInEnabled) {
        ManualEntryPickerButton(
            label = stringResource(R.string.cycle_reminders_time, checkInTime),
            value = checkInTime,
            icon = Icons.Outlined.Schedule,
            enabled = true,
            onClick = onEditTime,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    SettingsSwitchRow(
        title = stringResource(R.string.cycle_reminders_window_title),
        body = stringResource(R.string.cycle_reminders_window_body),
        checked = config.periodWindowEnabled,
        onCheckedChange = editor::setPeriodWindow,
    )
    if (config.periodWindowEnabled) {
        val leadOptions = CycleReminderConfig.LeadDaysRange.toList()
        OptionDropdown(
            label = stringResource(R.string.cycle_reminders_lead_label),
            options = leadOptions,
            selected = config.periodWindowLeadDays,
            optionText = { pluralStringResource(R.plurals.cycle_reminders_lead_days, it, it) },
            enabled = true,
            onSelect = { it?.let(editor::setPeriodWindowLeadDays) },
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    SettingsSwitchRow(
        title = stringResource(R.string.cycle_reminders_late_title),
        body = stringResource(R.string.cycle_reminders_late_body),
        checked = config.lateCycleEnabled,
        onCheckedChange = editor::setLateCycle,
    )
    if (config.lateCycleEnabled) {
        val graceOptions = CycleReminderConfig.GraceDaysRange.toList()
        OptionDropdown(
            label = stringResource(R.string.cycle_reminders_late_title),
            options = graceOptions,
            selected = config.lateCycleGraceDays,
            optionText = { pluralStringResource(R.plurals.cycle_reminders_grace_days, it, it) },
            enabled = true,
            onSelect = { it?.let(editor::setLateCycleGraceDays) },
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    CycleVisibilityChoice(config = config, editor = editor)
}

@Composable
private fun CycleVisibilityChoice(config: CycleReminderConfig, editor: CycleReminderEditor) {
    Text(text = stringResource(R.string.cycle_reminders_visibility_title), style = MaterialTheme.typography.labelLarge)
    Column(modifier = Modifier.selectableGroup()) {
        CycleReminderVisibility.entries.forEach { option ->
            val (title, body) = when (option) {
                CycleReminderVisibility.CONCEALED ->
                    R.string.cycle_reminders_visibility_concealed to R.string.cycle_reminders_visibility_concealed_body
                CycleReminderVisibility.DESCRIPTIVE ->
                    R.string.cycle_reminders_visibility_descriptive to R.string.cycle_reminders_visibility_descriptive_body
                CycleReminderVisibility.CUSTOM ->
                    R.string.cycle_reminders_visibility_custom to R.string.cycle_reminders_visibility_custom_body
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = config.visibility == option, role = Role.RadioButton, onClick = { editor.setVisibility(option) })
                    .padding(vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = config.visibility == option, onClick = null)
                Column(modifier = Modifier.padding(start = Spacing.sm)) {
                    Text(text = stringResource(title), style = MaterialTheme.typography.bodyMedium)
                    Text(text = stringResource(body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (config.visibility == CycleReminderVisibility.CUSTOM) {
        OutlinedTextField(
            value = config.customTitle,
            onValueChange = editor::setCustomTitle,
            label = { Text(stringResource(R.string.cycle_reminders_custom_title)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = config.customBody,
            onValueChange = editor::setCustomBody,
            label = { Text(stringResource(R.string.cycle_reminders_custom_body)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}


/** The pill scheme's daily reminder. The scheme itself, its days and its pack, is kept in Settings → Cycle. */
@Composable
private fun PillReminderRows(
    pill: PillPlan,
    hasNotificationPermission: Boolean,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onRequestNotificationPermission: () -> Unit,
    onSetPillReminder: (Boolean) -> Unit,
    onSetPillReminderTime: (LocalTime) -> Unit,
) {
    var editingTime by remember { mutableStateOf(false) }
    SettingsSwitchRow(
        title = stringResource(R.string.cycle_pill_reminder),
        body = stringResource(R.string.cycle_pill_reminder_body),
        checked = pill.reminderEnabled,
        onCheckedChange = { enabled ->
            if (enabled && !hasNotificationPermission) onRequestNotificationPermission()
            onSetPillReminder(enabled)
        },
    )
    if (pill.reminderEnabled) {
        val time = dateTimeFormatterProvider.shortTime().format(pill.reminderTime)
        ManualEntryPickerButton(
            label = stringResource(R.string.cycle_reminders_time, time),
            value = time,
            icon = Icons.Outlined.Schedule,
            enabled = true,
            onClick = { editingTime = true },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (editingTime) {
        ManualEntryTimePickerDialog(
            selectedTime = pill.reminderTime,
            onDismiss = { editingTime = false },
            onConfirm = { time ->
                editingTime = false
                onSetPillReminderTime(time)
            },
        )
    }
}
