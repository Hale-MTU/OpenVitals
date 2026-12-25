package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import tech.mmarca.openvitals.MainActivity
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.navigation.EXTRA_OPENVITALS_ROUTE
import tech.mmarca.openvitals.navigation.Screen

internal const val RecordingChannelId = "activity_recording"

internal fun Context.recordingNotificationBuilder(status: ActivityRecordingStatus): NotificationCompat.Builder {
    // A timed rest is still recording. Only a pause requires the user to resume.
    val label = if (status == ActivityRecordingStatus.PAUSED) {
        R.string.activity_entry_recording_paused
    } else {
        R.string.activity_entry_recording_active
    }
    val public = NotificationCompat.Builder(this, RecordingChannelId)
        .setSmallIcon(R.drawable.ic_stat_activity_recording)
        .setContentTitle(getString(R.string.app_name))
        .setContentText(getString(label))
        .setShowWhen(false)
        .build()
    return NotificationCompat.Builder(this, RecordingChannelId)
        .setSmallIcon(R.drawable.ic_stat_activity_recording)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(public)
}

/** Opens the recording, or the review of a finished one. */
internal fun Context.recordingContentIntent(): PendingIntent = PendingIntent.getActivity(
    this,
    RequestOpenApp,
    Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_OPENVITALS_ROUTE, Screen.ActivityEntry.createRoute())
    },
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

/** Nobody tapped Finish, so this is how the user learns that the workout waits for its review. */
@SuppressLint("MissingPermission")
internal fun Context.notifyLongStopFinished() {
    runCatching {
        val text = getString(R.string.recording_long_stop_finished)
        NotificationManagerCompat.from(this).notify(
            LongStopNotificationId,
            NotificationCompat.Builder(this, RecordingChannelId)
                .setSmallIcon(R.drawable.ic_stat_activity_recording)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(recordingContentIntent())
                .setAutoCancel(true)
                .build(),
        )
    }
}

/** The finished workout was saved or discarded, or a new one began. */
internal fun Context.cancelLongStopNotification() {
    runCatching { NotificationManagerCompat.from(this).cancel(LongStopNotificationId) }
}

private const val LongStopNotificationId = 4028
private const val RequestOpenApp = 10
