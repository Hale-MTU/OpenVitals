package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.ExerciseTypeNames
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryType
import tech.mmarca.openvitals.features.manualentry.activity.DefaultActivityEntryTypes
import tech.mmarca.openvitals.features.manualentry.activity.supportsLiveRecording
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton

internal enum class LocalRecordingAction(val intentAction: String, val label: Int) {
    START("tech.mmarca.openvitals.action.REQUEST_RECORDING_START", R.string.recording_control_prepare),
    FINISH("tech.mmarca.openvitals.action.REQUEST_RECORDING_FINISH", R.string.action_finish),
    MARKER("tech.mmarca.openvitals.action.REQUEST_RECORDING_MARKER", R.string.activity_entry_recording_marker),
}

internal val Intent.localRecordingAction: LocalRecordingAction?
    get() = LocalRecordingAction.entries.firstOrNull { it.intentAction == action }

internal const val LocalRecordingActivityTypeExtra = "tech.mmarca.openvitals.extra.RECORDING_ACTIVITY_TYPE"

internal fun localRecordingActivityType(requestedType: String?): ActivityEntryType? {
    if (requestedType.isNullOrEmpty() || requestedType.length > 64) return null
    val exerciseType = ExerciseTypeNames.byName[requestedType]
    return DefaultActivityEntryTypes.firstOrNull {
        it.supportsLiveRecording && (it.id == requestedType || it.exerciseType == exerciseType)
    }
}

internal fun Context.recorderDeviceUnlocked(): Boolean =
    getSystemService(KeyguardManager::class.java)?.let { !it.isDeviceLocked && !it.isKeyguardLocked } == true

/** A request cannot carry a confirmation or a session token supplied by another app. */
internal class LocalRecordingConsent(
    val action: LocalRecordingAction,
    private val sessionToken: Long,
    private val receivedAtMillis: Long,
) {
    private var consumed = false

    fun cancel() { consumed = true }

    fun confirm(enabled: Boolean, unlocked: Boolean, currentToken: Long, nowMillis: Long): Boolean {
        if (consumed) return false
        consumed = true
        return enabled && unlocked && sessionToken == currentToken && nowMillis - receivedAtMillis in 0L..30_000L
    }
}

@Composable
internal fun LocalRecordingConfirmation(
    action: LocalRecordingAction,
    activityTypeLabel: Int?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val body = when (action) {
        LocalRecordingAction.START -> stringResource(R.string.recording_control_start_body, stringResource(checkNotNull(activityTypeLabel)))
        LocalRecordingAction.FINISH -> stringResource(R.string.recording_control_finish_body)
        LocalRecordingAction.MARKER -> stringResource(R.string.recording_control_marker_body)
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.recording_control_confirm)) },
        text = { Text(body) },
        confirmButton = { OpenVitalsTextButton(onClick = onConfirm) { Text(stringResource(action.label)) } },
        dismissButton = { OpenVitalsTextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}
