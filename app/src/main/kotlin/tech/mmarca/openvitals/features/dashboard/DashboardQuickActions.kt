package tech.mmarca.openvitals.features.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.OpenVitalsButton
import tech.mmarca.openvitals.ui.components.OpenVitalsIconButton
import tech.mmarca.openvitals.ui.components.OpenVitalsIconSurfaceButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTonalButton
import tech.mmarca.openvitals.ui.components.isLargeText
import tech.mmarca.openvitals.ui.theme.LayoutMetrics

@Composable
internal fun DashboardQuickActions(
    isEditingDashboard: Boolean,
    onOpenLog: () -> Unit,
    onStartActivity: () -> Unit,
    onToggleDashboardEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isLargeText()) {
        // Side by side, "Start workout" would lose its end.
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(DashboardActionsSpacing),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(DashboardActionsSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LogButton(onClick = onOpenLog, modifier = Modifier.weight(1f))
                EditDashboardButton(isEditingDashboard, onToggleDashboardEdit)
            }
            StartWorkoutButton(onClick = onStartActivity, modifier = Modifier.fillMaxWidth())
        }
        return
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(DashboardActionsSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LogButton(onClick = onOpenLog, modifier = Modifier.weight(1f))
        StartWorkoutButton(onClick = onStartActivity, modifier = Modifier.weight(1f))
        EditDashboardButton(isEditingDashboard, onToggleDashboardEdit)
    }
}

@Composable
private fun LogButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OpenVitalsTonalButton(
        onClick = onClick,
        contentPadding = DashboardQuickActionContentPadding,
        modifier = modifier.heightIn(min = DashboardQuickActionHeight),
    ) {
        Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = null,
            modifier = Modifier.size(DashboardQuickActionIconSize),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.dashboard_action_log),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StartWorkoutButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OpenVitalsButton(
        onClick = onClick,
        contentPadding = DashboardQuickActionContentPadding,
        modifier = modifier.heightIn(min = DashboardQuickActionHeight),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.DirectionsRun,
            contentDescription = null,
            modifier = Modifier.size(DashboardQuickActionIconSize),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.dashboard_action_start_workout),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EditDashboardButton(isEditingDashboard: Boolean, onToggleDashboardEdit: () -> Unit) {
    if (isEditingDashboard) {
        // Edits save as they happen, so this only leaves edit mode: a filled
        // check in the pencil's slot reads as the way out.
        OpenVitalsIconSurfaceButton(
            onClick = onToggleDashboardEdit,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(LayoutMetrics.minTouchTarget),
        ) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = stringResource(R.string.cd_finish_dashboard_editing),
                modifier = Modifier.size(20.dp),
            )
        }
    } else {
        OpenVitalsIconButton(onClick = onToggleDashboardEdit) {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = stringResource(R.string.cd_edit_dashboard),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
