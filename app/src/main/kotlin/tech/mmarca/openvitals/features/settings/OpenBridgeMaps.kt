package tech.mmarca.openvitals.features.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** OpenBridge's map screen. It downloads a map and its elevation tiles and hands them back here. */
internal const val OpenBridgeDownloadMapsAction = "tech.mmarca.openvitals.bridge.action.DOWNLOAD_MAPS"

/**
 * Opens OpenBridge's map screen, or null when no OpenBridge that has one is installed. Looked up
 * again on every resume: OpenBridge may have been installed in the meantime.
 *
 * The screen opens in OpenBridge's own task. Started in this one, it stayed on top here while a
 * map downloaded, and OpenVitals' icon showed OpenBridge.
 */
@Composable
internal fun rememberOpenBridgeMaps(): (() -> Unit)? {
    val context = LocalContext.current
    var available by remember { mutableStateOf(context.hasOpenBridgeMaps()) }
    LifecycleResumeEffect(Unit) {
        available = context.hasOpenBridgeMaps()
        onPauseOrDispose {}
    }
    return if (available) {
        {
            try {
                context.startActivity(Intent(OpenBridgeDownloadMapsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                available = false
            }
        }
    } else {
        null
    }
}

private fun Context.hasOpenBridgeMaps(): Boolean =
    packageManager.queryIntentActivities(Intent(OpenBridgeDownloadMapsAction), 0).isNotEmpty()
