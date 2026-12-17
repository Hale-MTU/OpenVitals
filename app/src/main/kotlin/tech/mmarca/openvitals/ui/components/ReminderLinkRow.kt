package tech.mmarca.openvitals.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R

/**
 * A screen's line about its reminders, which are set in Settings → Reminders: whether they are
 * on, and a tap that goes there. [problem], when something keeps them from showing, says so in
 * place of on and off, so it is seen where the reminders are missed.
 */
@Composable
fun ReminderLinkRow(
    enabled: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    problem: String? = null,
) {
    OpenVitalsListRow(
        title = stringResource(R.string.settings_reminders_group_title),
        icon = if (enabled) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
        iconTint = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        supporting = problem ?: stringResource(if (enabled) R.string.reminders_state_on else R.string.reminders_state_off),
        onClick = onOpen,
        modifier = modifier,
    )
}
