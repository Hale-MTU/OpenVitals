package tech.mmarca.openvitals.ui.components

import android.Manifest
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import tech.mmarca.openvitals.core.reminders.hasNotificationPermission
import tech.mmarca.openvitals.core.reminders.openAppNotificationSettings

/** Runs what a reminder switch asked for once notifications may be posted. */
@Stable
fun interface NotificationPermissionRequest {
    fun request(onGranted: () -> Unit)
}

/**
 * Asks for the notification permission before a reminder is turned on, and runs what was asked
 * for once it is there; a refusal leaves the reminder off. Before Android 13 there is nothing to
 * ask. When Android no longer shows its prompt, because the permission was refused for good, the
 * app's notification settings open instead: a button that does nothing is worse than a detour.
 * [onResult] hears every answer, so a screen can read the permission again.
 */
@Composable
fun rememberNotificationPermissionRequest(onResult: (Boolean) -> Unit = {}): NotificationPermissionRequest {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val currentOnResult by rememberUpdatedState(onResult)
    val pending = remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val onGranted = pending.value
        pending.value = null
        currentOnResult(granted)
        when {
            granted -> onGranted?.invoke()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS) ->
                openAppNotificationSettings(context)
        }
    }
    return remember(launcher, context) {
        NotificationPermissionRequest { onGranted ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasNotificationPermission(context)) {
                onGranted()
            } else {
                pending.value = onGranted
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
