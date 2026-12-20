package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import androidx.core.app.NotificationCompat
import tech.mmarca.openvitals.R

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
