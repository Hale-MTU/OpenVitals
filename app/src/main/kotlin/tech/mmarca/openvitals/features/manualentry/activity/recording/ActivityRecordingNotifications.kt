package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import tech.mmarca.openvitals.MainActivity
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.navigation.EXTRA_OPENVITALS_ROUTE
import tech.mmarca.openvitals.navigation.Screen

internal fun Context.recordingNotification(
    state: ActivityRecordingState,
    formatter: UnitFormatter,
    showRedactedStatus: Boolean,
    appLocked: Boolean,
    actionIntent: (String, Int) -> PendingIntent,
): Notification {
    val builder = recordingNotificationBuilder()
        .setOngoing(true)
        .setAutoCancel(false)
        .setContentIntent(openRecordingIntent(10))
    if (showRedactedStatus || appLocked) {
        // Never put health values or controls in a notification that can be shown at keyguard.
        builder.setVisibility(if (showRedactedStatus) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_SECRET)
            .setContentText(getString(state.redactedRecorderStatus()))
            .setShowWhen(false)
        return builder.buildOngoingRecording()
    }

    builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
    if (state.isMotionPaused) builder.setContentTitle(getString(R.string.activity_entry_recording_motion_paused))
    val text = if (state.armedStartMode != null) {
        val now = SystemClock.elapsedRealtime()
        when (val status = state.armedStartStatus(now)) {
            R.string.recording_start_countdown -> getString(status, state.startSecondsRemaining(now))
            else -> getString(status)
        }
    } else ActivityRecordingNotificationText(this, formatter).notificationText(state)
    builder.setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
    fun action(label: Int, command: String, requestCode: Int) {
        builder.addAction(R.drawable.ic_stat_activity_recording, getString(label), actionIntent(command, requestCode))
    }
    when {
        state.armedStartMode != null -> action(R.string.action_cancel, ActivityRecordingService.ActionCancelStart, 13)
        state.status == ActivityRecordingStatus.RECORDING -> action(R.string.action_pause, ActivityRecordingService.ActionPause, 11)
        state.status == ActivityRecordingStatus.PAUSED -> {
            action(R.string.action_resume, ActivityRecordingService.ActionResume, 12)
            if (state.isMotionPaused) {
                action(R.string.activity_entry_recording_stay_paused, ActivityRecordingService.ActionPause, 11)
            }
        }
    }
    if (state.isPlanRun && !state.isPlanComplete) {
        when (state.status) {
            ActivityRecordingStatus.RECORDING ->
                action(R.string.activity_recording_plan_done, ActivityRecordingService.ActionCompletePlanStep, 14)
            ActivityRecordingStatus.RESTING ->
                action(R.string.activity_recording_plan_skip_rest, ActivityRecordingService.ActionSkipPlanRest, 15)
            else -> Unit
        }
    }
    return builder.buildOngoingRecording()
}

private fun NotificationCompat.Builder.buildOngoingRecording(): Notification = build().apply {
    flags = flags or Notification.FLAG_NO_CLEAR
}

internal fun ActivityRecordingState.redactedRecorderStatus(): Int = when {
    armedStartMode != null -> R.string.recording_start_armed
    status == ActivityRecordingStatus.PAUSED || status == ActivityRecordingStatus.RESTING ->
        R.string.activity_entry_recording_paused
    else -> R.string.activity_entry_recording_active
}

private fun Context.recordingNotificationBuilder() = NotificationCompat.Builder(this, ChannelId)
    .setSmallIcon(R.drawable.ic_stat_activity_recording)
    .setContentTitle(getString(R.string.activity_recording_notification_title))
    .setCategory(NotificationCompat.CATEGORY_WORKOUT)
    .setPriority(NotificationCompat.PRIORITY_LOW)
    .setOnlyAlertOnce(true)
    .setSilent(true)

private fun Context.openRecordingIntent(requestCode: Int): PendingIntent = PendingIntent.getActivity(
    this,
    requestCode,
    Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_OPENVITALS_ROUTE, Screen.ActivityEntry.createRoute())
    },
    PendingIntent.FLAG_IMMUTABLE,
)

@SuppressLint("MissingPermission") // A notification permission revoked during a recording also hides its review alert.
internal fun postRecordingReviewNotification(context: Context) {
    if (!ActivityRecordingController.hasNotificationPermission(context)) return
    val notification = context.recordingNotificationBuilder()
        .setContentTitle(context.getString(R.string.recording_review_ready))
        .setVisibility(NotificationCompat.VISIBILITY_SECRET)
        .setShowWhen(false)
        .setAutoCancel(true)
        .setContentIntent(context.openRecordingIntent(16))
        .build()
    runCatching { NotificationManagerCompat.from(context).notify(RecordingReviewNotificationId, notification) }
}

internal fun cancelRecordingReviewNotification(context: Context) {
    runCatching { NotificationManagerCompat.from(context).cancel(RecordingReviewNotificationId) }
}

private const val RecordingReviewNotificationId = 4028
