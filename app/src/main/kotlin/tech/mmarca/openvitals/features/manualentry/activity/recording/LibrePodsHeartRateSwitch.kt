package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dagger.hilt.android.EntryPointAccessors
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.healthconnect.HealthConnectUiEntryPoint
import tech.mmarca.openvitals.healthconnect.LibrePodsHeartRatePermission
import tech.mmarca.openvitals.healthconnect.missingLibrePodsHeartRatePermission
import tech.mmarca.openvitals.ui.components.InlineGrantPrompt
import tech.mmarca.openvitals.ui.components.rememberHealthConnectPermissionLauncher

@Composable
internal fun LibrePodsHeartRateSwitch(checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val title = stringResource(R.string.librepods_name)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = stringResource(R.string.activity_recording_librepods_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
            onCheckedChange = onCheckedChange,
        )
    }
    if (checked && enabled) LibrePodsHeartRateGrantPrompt()
}

@Composable
internal fun LibrePodsHeartRateGrantPrompt(readError: ScreenError.PermissionDenied? = null) {
    val context = LocalContext.current.applicationContext
    val healthConnect = remember(context) {
        EntryPointAccessors.fromApplication(context, HealthConnectUiEntryPoint::class.java).healthConnectManager()
    }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val launcher = rememberHealthConnectPermissionLauncher(onResult = { refresh++ })
    val missingPermission by produceState<String?>(null, healthConnect, refresh, readError) {
        value = healthConnect.missingLibrePodsHeartRatePermission()
    }
    val permission = missingPermission ?: return
    val heartRate = permission == LibrePodsHeartRatePermission
    InlineGrantPrompt(
        message = stringResource(
            if (heartRate) R.string.activity_recording_librepods_heart_rate_grant
            else R.string.activity_recording_librepods_background_grant,
        ),
        actionLabel = stringResource(if (heartRate) R.string.action_grant_permission else R.string.data_sharing_background_action),
        onGrant = { launcher.launch(setOf(permission)) },
    )
}
