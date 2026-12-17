package tech.mmarca.openvitals.data.repository

import android.content.SharedPreferences

internal class AmbiguousRestorePreferenceCommit : IllegalStateException("Restore preference commit failed; reopen the app.")

internal inline fun SharedPreferences.editForRestore(
    restoring: Boolean = true,
    write: SharedPreferences.Editor.() -> Unit,
) {
    val editor = edit().apply(write)
    if (!restoring) {
        editor.apply()
        return
    }
    // Even a failed commit can have updated the in-process SharedPreferences map.
    val committed = try { editor.commit() } catch (_: RuntimeException) { false }
    if (!committed) throw AmbiguousRestorePreferenceCommit()
}
