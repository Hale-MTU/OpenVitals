package tech.mmarca.openvitals.openwatch

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.client.OpenLinkSessionMetrics
import tech.mmarca.openvitals.MainActivity
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.AppForegroundGate
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.navigation.EXTRA_OPENVITALS_ROUTE
import tech.mmarca.openvitals.navigation.Screen

/** What the ongoing notification of a workout on the watch says: the time and the heart rate. Null for none. */
internal data class WatchNotificationContent(
    val elapsedSeconds: Int?,
    val heartRateBpm: Int?,
    val paused: Boolean,
)

/**
 * The notification is there while the app is in use (in the foreground) and a workout the watch records runs
 * or is paused; the watch keeps recording without it, so nothing is promised when the app is not shown. Null
 * when there is none to show.
 */
internal fun watchNotificationContent(
    inForeground: Boolean,
    phase: OpenLinkRecordingPhase?,
    metrics: OpenLinkLiveMetrics?,
): WatchNotificationContent? {
    if (!inForeground || phase == null) return null
    if (phase != OpenLinkRecordingPhase.RECORDING && phase != OpenLinkRecordingPhase.PAUSED) return null
    return WatchNotificationContent(
        elapsedSeconds = metrics?.elapsedSeconds,
        heartRateBpm = metrics?.heartRateBpm,
        paused = phase == OpenLinkRecordingPhase.PAUSED,
    )
}

/**
 * The ongoing notification of a workout a watch records, while the app is in the foreground. It is posted
 * from the app's process only: no foreground service (the watch records, this app shows), so when the system
 * ends the process the notification goes with it. It uses the recording notification's channel.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class WatchWorkoutNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val foregroundGate: AppForegroundGate,
    private val unitFormatter: UnitFormatter,
) {
    internal fun run(
        scope: CoroutineScope,
        workout: StateFlow<WatchWorkoutState?>,
        metrics: Flow<OpenLinkSessionMetrics>,
    ) {
        scope.launch {
            // The figures are collected only while the app is in the foreground: the process is in use then.
            val figures: Flow<OpenLinkSessionMetrics?> = foregroundGate.foregroundFlow.flatMapLatest { inForeground ->
                if (inForeground) metrics.onStart<OpenLinkSessionMetrics?> { emit(null) } else flowOf(null)
            }
            var last: OpenLinkSessionMetrics? = null
            combine(foregroundGate.foregroundFlow, workout, figures) { inForeground, held, figure ->
                if (figure != null) last = figure
                val own = last?.takeIf { held != null && it.sessionId == held.sessionId }?.metrics
                watchNotificationContent(inForeground, held?.phase, own)
            }.distinctUntilChanged().collect(::show)
        }
    }

    private fun show(content: WatchNotificationContent?) {
        val manager = NotificationManagerCompat.from(context)
        if (content == null) {
            manager.cancel(NOTIFICATION_ID)
            return
        }
        if (!manager.areNotificationsEnabled()) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.activity_recording_notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            context,
            REQUEST_OPEN,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPENVITALS_ROUTE, Screen.ActivityEntry.createRoute())
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = listOfNotNull(
            content.elapsedSeconds?.let(::clock),
            content.heartRateBpm?.let { context.getString(R.string.activity_recording_notification_heart_rate, unitFormatter.count(it)) },
            context.getString(R.string.watch_workout_phase_paused).takeIf { content.paused },
        ).joinToString(" · ").ifEmpty { context.getString(R.string.watch_live_waiting_short) }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_activity_recording)
            .setContentTitle(context.getString(R.string.watch_live_notification_title))
            .setContentText(text)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    private fun clock(seconds: Int): String {
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    private companion object {
        /** The recording notification's channel, shared with [tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingService]. */
        const val CHANNEL_ID = "activity_recording"
        const val NOTIFICATION_ID = 4028
        const val REQUEST_OPEN = 4028
    }
}
