package tech.mmarca.openvitals.features.medications

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderNotificationService
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.InlineGrantPrompt
import tech.mmarca.openvitals.ui.components.OpenVitalsFilledButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton

/**
 * The reminder switches, on the screen they serve. Off, it offers to turn them on, which asks for
 * the notification permission first. On, it says what to expect, offers the follow-up, and shows
 * how many reminders of the last week this phone delivered late or not at all, when any were.
 */
@Composable
internal fun MedicationRemindersCard(
    state: MedicationsUiState,
    canNotify: Boolean,
    onTurnOn: () -> Unit,
    onTurnOff: () -> Unit,
    onFollowUpChange: (Boolean) -> Unit,
) {
    DetailSectionCard(title = stringResource(R.string.medications_reminders_title), modifier = Modifier.fillMaxWidth()) {
        when {
            !state.remindersEnabled -> {
                Text(text = stringResource(R.string.medications_reminders_off_body), style = MaterialTheme.typography.bodyMedium)
                OpenVitalsFilledButton(onClick = onTurnOn, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.medications_reminders_turn_on))
                }
            }
            // Turned on, and the permission has gone since: Android takes it back from an app left unused.
            !canNotify -> InlineGrantPrompt(
                message = stringResource(R.string.medications_reminders_permission),
                actionLabel = stringResource(R.string.action_grant_permission),
                onGrant = onTurnOn,
            )
            else -> {
                Text(text = stringResource(R.string.medications_reminders_on_body), style = MaterialTheme.typography.bodyMedium)
                FilterChip(
                    selected = state.followUpEnabled,
                    onClick = { onFollowUpChange(!state.followUpEnabled) },
                    label = { Text(stringResource(R.string.medications_reminders_follow_up)) },
                )
                if (state.lateReminders > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.medications_reminders_late, state.lateReminders, state.lateReminders),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                // Android gives an app nothing stronger than its own channel, which the user may let through Do Not Disturb.
                Text(
                    text = stringResource(R.string.medications_reminders_dnd_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val context = LocalContext.current
                OpenVitalsTextButton(onClick = { openReminderChannelSettings(context) }) {
                    Text(stringResource(R.string.medications_reminders_notification_settings))
                }
                OpenVitalsTextButton(onClick = onTurnOff) { Text(stringResource(R.string.medications_reminders_turn_off)) }
            }
        }
    }
}

/**
 * The system's page for the medication reminders channel, where the sound is chosen and the
 * channel may be allowed through Do Not Disturb. A phone without that page does nothing.
 */
private fun openReminderChannelSettings(context: Context) {
    val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, MedicationReminderNotificationService.ChannelId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
    }
}
