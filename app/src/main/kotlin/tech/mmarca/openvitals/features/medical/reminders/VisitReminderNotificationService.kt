package tech.mmarca.openvitals.features.medical.reminders

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openvitals.MainActivity
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.reminders.hasNotificationPermission
import tech.mmarca.openvitals.navigation.EXTRA_OPENVITALS_ROUTE
import tech.mmarca.openvitals.navigation.Screen

/**
 * Posts the reminder to book a planned visit. It names no doctor and no visit, on the lock
 * screen or off it: a tap opens the visit, where the doctor's phone number and booking link are.
 */
@Singleton
class VisitReminderNotificationService @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    init {
        createNotificationChannel()
    }

    /** One notification per visit: [visitId] is its tag, so two visits due the same morning both show. */
    @SuppressLint("MissingPermission")
    fun show(visitId: String) {
        if (!hasNotificationPermission(context)) return
        val body = context.getString(R.string.visit_reminder_body)
        val notification = NotificationCompat.Builder(context, ChannelId)
            .setSmallIcon(R.drawable.ic_stat_visit_reminder)
            .setContentTitle(context.getString(R.string.visit_reminder_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openVisitPendingIntent(visitId))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        NotificationManagerCompat.from(context).notify(visitId, NotificationId, notification)
    }

    fun cancel(visitId: String) {
        NotificationManagerCompat.from(context).cancel(visitId, NotificationId)
    }

    /** The data URI makes each visit's intent its own: extras alone do not tell two PendingIntents apart. */
    private fun openVisitPendingIntent(visitId: String): PendingIntent =
        PendingIntent.getActivity(
            context,
            RequestOpenVisit,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                data = Uri.parse("openvitals-visit://reminder/${Uri.encode(visitId)}")
                putExtra(EXTRA_OPENVITALS_ROUTE, Screen.MedicalRecordDetail.createManualVisitRoute(visitId))
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            ChannelId,
            context.getString(R.string.visit_reminder_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.visit_reminder_channel_desc)
            enableVibration(true)
            setShowBadge(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    internal companion object {
        const val ChannelId = "visit_reminders"
        const val NotificationId = 4140
        const val RequestOpenVisit = 4141
    }
}
