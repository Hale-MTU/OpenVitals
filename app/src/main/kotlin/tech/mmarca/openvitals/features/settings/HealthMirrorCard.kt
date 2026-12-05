package tech.mmarca.openvitals.features.settings

import android.text.format.DateUtils
import android.text.format.Formatter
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
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.permission.HealthPermission
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.NumberFormat
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton

/** The local copy of Health Connect: when it was last brought level, how big it is, and a rebuild. */
@Composable
internal fun HealthMirrorCard(
    onGrantPermissions: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HealthMirrorSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    val context = LocalContext.current
    val status = state.status
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = stringResource(R.string.health_mirror_title), style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(R.string.health_mirror_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            val updated = status?.lastPullMillis?.let { millis ->
                stringResource(
                    R.string.health_mirror_updated,
                    DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
                )
            } ?: stringResource(R.string.health_mirror_never)
            SecondaryLine(updated)
            if (status != null && status.lastPullMillis != null) {
                when {
                    !status.historyComplete -> SecondaryLine(stringResource(R.string.health_mirror_filling))
                    // Whole and level, nothing waiting to be saved: say so, so no one wonders.
                    status.waiting == 0 && !state.paused -> SecondaryLine(stringResource(R.string.health_mirror_all_synced))
                }
            }
            if (status != null) {
                SecondaryLine(
                    stringResource(
                        R.string.health_mirror_size,
                        NumberFormat.getIntegerInstance().format(status.records),
                        Formatter.formatShortFileSize(context, status.bytes),
                    ),
                )
            }
            if (state.paused) SecondaryLine(stringResource(R.string.health_mirror_paused))
            if (status != null && status.waiting > 0) {
                SecondaryLine(
                    stringResource(R.string.health_mirror_waiting, NumberFormat.getIntegerInstance().format(status.waiting)),
                )
            }
            if (status != null && status.typesWaitingForPermission.isNotEmpty()) {
                GrantLine(stringResource(R.string.health_mirror_waiting_permission)) {
                    onGrantPermissions(status.typesWaitingForPermission.mapTo(mutableSetOf(), HealthPermission::getWritePermission))
                }
            }
            if (status != null && status.refused > 0) {
                SecondaryLine(
                    stringResource(R.string.health_mirror_refused, NumberFormat.getIntegerInstance().format(status.refused)),
                )
                OpenVitalsOutlinedButton(
                    onClick = viewModel::discardRefused,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    Text(stringResource(R.string.health_mirror_discard_refused))
                }
            }
            if (state.missingBackgroundRead) {
                GrantLine(stringResource(R.string.health_mirror_background_hint)) {
                    onGrantPermissions(setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND))
                }
            }
            if (state.missingHistoryRead) {
                GrantLine(stringResource(R.string.health_mirror_history_hint)) {
                    onGrantPermissions(setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY))
                }
            }
            OpenVitalsOutlinedButton(
                onClick = viewModel::rebuild,
                enabled = !state.rebuilding && !state.paused,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) {
                Text(stringResource(R.string.health_mirror_rebuild))
            }
        }
    }
}

@Composable
private fun SecondaryLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun GrantLine(text: String, onGrant: () -> Unit) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
    OpenVitalsOutlinedButton(onClick = onGrant, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(stringResource(R.string.action_grant))
    }
}
