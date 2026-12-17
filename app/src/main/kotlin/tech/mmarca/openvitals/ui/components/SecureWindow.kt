package tech.mmarca.openvitals.ui.components

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.util.WeakHashMap

/**
 * Keeps the window out of screenshots, screen recordings and the recents thumbnail while this is
 * in the composition. Dialogs and sheets opened over it inherit the flag.
 *
 * The setting, the app lock before Android 13 and a password on screen can ask at once, so this
 * is the only place that may touch FLAG_SECURE: the flag goes when the last of them leaves.
 */
@Composable
fun SecureWindow() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        SecureWindowHolds.hold(window)
        onDispose { SecureWindowHolds.release(window) }
    }
}

/** How many places hold each window secure. Main thread only, as effects are. */
internal object SecureWindowHolds {
    private val holds = WeakHashMap<Window, Int>()

    fun hold(window: Window) {
        val before = holds[window] ?: 0
        holds[window] = before + 1
        if (before == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun release(window: Window) {
        val left = (holds[window] ?: return) - 1
        if (left > 0) {
            holds[window] = left
        } else {
            holds.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
