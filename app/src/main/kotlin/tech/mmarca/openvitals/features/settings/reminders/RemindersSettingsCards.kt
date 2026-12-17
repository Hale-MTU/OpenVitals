package tech.mmarca.openvitals.features.settings.reminders

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.reminders.openAppNotificationSettings
import tech.mmarca.openvitals.core.reminders.openNotificationChannelSettings
import tech.mmarca.openvitals.features.medical.repeatText
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderNotificationService
import tech.mmarca.openvitals.features.settings.SettingsSwitchRow
import tech.mmarca.openvitals.ui.components.InlineGrantPrompt
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * What every reminder shares: whether notifications may be posted at all, that Android may
 * deliver one late, and that Do Not Disturb silences them unless a kind is let through.
 */
@Composable
internal fun RemindersAboutCard(canNotify: Boolean, onGrant: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(LayoutMetrics.cardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            if (!canNotify) {
                InlineGrantPrompt(
                    message = stringResource(R.string.reminders_permission_missing),
                    actionLabel = stringResource(R.string.action_grant_permission),
                    onGrant = onGrant,
                )
            }
            Text(
                text = stringResource(R.string.reminders_about),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OpenVitalsTextButton(onClick = { openAppNotificationSettings(context) }) {
                Text(stringResource(R.string.reminders_notification_settings))
            }
        }
    }
}

/**
 * The medication reminders: one at each dose time, the follow-up, and how many of the last week
 * this phone delivered late or not at all. Medication reminders matter most, so their own channel
 * is a tap away, where they can be let through Do Not Disturb.
 */
@Composable
internal fun MedicationRemindersSettingsCard(
    state: MedicationRemindersState,
    onTurnOn: () -> Unit,
    onTurnOff: () -> Unit,
    onFollowUpChange: (Boolean) -> Unit,
    onMedicationChange: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(LayoutMetrics.cardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(text = stringResource(R.string.medication_reminder_channel), style = MaterialTheme.typography.titleSmall)
            SettingsSwitchRow(
                title = stringResource(R.string.medications_reminders_switch),
                body = stringResource(R.string.medication_reminder_channel_desc),
                checked = state.enabled,
                onCheckedChange = { enabled -> if (enabled) onTurnOn() else onTurnOff() },
            )
            if (state.enabled) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsSwitchRow(
                    title = stringResource(R.string.medications_reminders_follow_up),
                    body = stringResource(R.string.medications_reminders_follow_up_body),
                    checked = state.followUp,
                    onCheckedChange = onFollowUpChange,
                )
                if (state.medications.size > 1 || state.medications.any { !it.on }) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(text = stringResource(R.string.medications_reminders_each), style = MaterialTheme.typography.labelLarge)
                    state.medications.forEach { row ->
                        MedicationSwitchRow(row = row, onChange = { on -> onMedicationChange(row.id, on) })
                    }
                }
                if (state.late > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.medications_reminders_late, state.late, state.late),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = stringResource(R.string.medications_reminders_reliability) + " " + stringResource(R.string.medications_reminders_dnd_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OpenVitalsTextButton(onClick = { openNotificationChannelSettings(context, MedicationReminderNotificationService.ChannelId) }) {
                    Text(stringResource(R.string.reminders_notification_settings))
                }
            }
        }
    }
}

/** One medication's switch: a reminder for it or none, on this phone. */
@Composable
private fun MedicationSwitchRow(row: MedicationReminderRow, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = row.on, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = row.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = row.on, onCheckedChange = null)
    }
}

/** Planned visits with a reminder still to come. Each is set on its visit, which a tap opens. */
@Composable
internal fun VisitRemindersCard(
    rows: List<VisitReminderRow>,
    formatters: DateTimeFormatterProvider,
    onOpenVisit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(LayoutMetrics.cardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(text = stringResource(R.string.visit_reminder_channel), style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(if (rows.isEmpty()) R.string.reminders_visits_none else R.string.reminders_visits_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            rows.forEach { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenVisit(row.visitId) }
                        .padding(vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.reminders_visit_on, formatters.mediumDate().format(row.remindOn)),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        row.repeatMonths?.let { months ->
                            Text(
                                text = repeatText(months),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
