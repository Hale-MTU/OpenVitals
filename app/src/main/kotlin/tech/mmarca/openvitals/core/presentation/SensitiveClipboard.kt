package tech.mmarca.openvitals.core.presentation

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.toClipEntry
import kotlin.coroutines.cancellation.CancellationException

/**
 * A plain-text clip marked sensitive, so Android 13 and later keep it out of the
 * copy preview and the keyboard's suggestions. Every report the app copies goes
 * through here: even a masked report says what the user imported or synced.
 */
fun sensitiveTextClip(label: CharSequence, text: CharSequence): ClipData =
    ClipData.newPlainText(label, text).apply {
        description.extras = PersistableBundle().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            } else {
                // The key Android 13 reads; older versions ignore it.
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
    }

/**
 * Copies [text] as a sensitive clip, and says whether Android took it. A copy never crashes: a
 * clip past Binder's transaction limit, such as a long import report with its log, comes back
 * from the clipboard service as a RuntimeException, and some devices refuse a clip outright.
 * On false the caller says the copy failed; the report can still be saved or shared.
 */
suspend fun Clipboard.setSensitiveText(label: String, text: String): Boolean =
    clipboardAccepted { setClipEntry(sensitiveTextClip(label, text).toClipEntry()) }

/** As the [Clipboard] overload, for code outside composition. */
fun ClipboardManager.setSensitiveText(label: CharSequence, text: CharSequence): Boolean =
    clipboardAccepted { setPrimaryClip(sensitiveTextClip(label, text)) }

/** Runs [copy]; false when the platform threw. A cancelled coroutine still cancels. */
internal inline fun clipboardAccepted(copy: () -> Unit): Boolean =
    try {
        copy()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: RuntimeException) {
        false
    }
