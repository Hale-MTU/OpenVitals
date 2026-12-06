package tech.mmarca.openvitals.features.medical.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One alarm for the next visit reminder, whichever visit it is for. It is not exact, so no
 * permission is asked for: a reminder to book a visit weeks ahead can come a few minutes late.
 */
@Singleton
class VisitReminderAlarmManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun schedule(triggerAtMillis: Long) {
        val pending = pendingIntent(PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
    }

    fun cancel() {
        val pending = pendingIntent(PendingIntent.FLAG_NO_CREATE) ?: return
        alarmManager.cancel(pending)
        pending.cancel()
    }

    private fun pendingIntent(flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            RequestAlarm,
            Intent(context, VisitReminderReceiver::class.java).setAction(VisitReminderReceiver.ActionAlarm),
            flags or PendingIntent.FLAG_IMMUTABLE,
        )

    internal companion object {
        const val RequestAlarm = 4140
    }
}
