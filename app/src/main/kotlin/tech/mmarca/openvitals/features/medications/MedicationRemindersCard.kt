package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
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
                OpenVitalsTextButton(onClick = onTurnOff) { Text(stringResource(R.string.medications_reminders_turn_off)) }
            }
        }
    }
}
