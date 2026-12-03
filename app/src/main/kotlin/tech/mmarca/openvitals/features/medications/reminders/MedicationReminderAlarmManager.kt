package tech.mmarca.openvitals.features.medications.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One moment to wake at: the next dose, follow-up or end of a snooze, whichever comes first. It is
 * armed twice, and neither alarm is exact, so no permission is asked for. The first is allowed
 * while the phone idles, where Android may still hold it back; the second asks for delivery within
 * a ten-minute window, which Android keeps while the phone is awake. Whichever fires first does
 * the work, and the other finds nothing left to do.
 */
@Singleton
class MedicationReminderAlarmManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /** A moment already past is asked for a second from now: an alarm dropped here would end the chain of reminders. */
    fun schedule(triggerAtMillis: Long, nowMillis: Long = System.currentTimeMillis()) {
        val at = maxOf(triggerAtMillis, nowMillis + MinimumLeadMillis)
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent(RequestWhileIdle, PendingIntent.FLAG_UPDATE_CURRENT)!!)
        alarmManager.setWindow(AlarmManager.RTC_WAKEUP, at, WindowMillis, pendingIntent(RequestWindow, PendingIntent.FLAG_UPDATE_CURRENT)!!)
    }

    fun cancel() {
        listOf(RequestWhileIdle, RequestWindow).forEach { request ->
            pendingIntent(request, PendingIntent.FLAG_NO_CREATE)?.let { pending ->
                alarmManager.cancel(pending)
                pending.cancel()
            }
        }
    }

    private fun pendingIntent(request: Int, extraFlags: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            request,
            Intent(context, MedicationReminderReceiver::class.java).setAction(MedicationReminderReceiver.ActionAlarm),
            extraFlags or PendingIntent.FLAG_IMMUTABLE,
        )

    internal companion object {
        const val RequestWhileIdle = 4130
        const val RequestWindow = 4131
        const val MinimumLeadMillis = 1_000L

        /** The shortest window Android accepts for an app that targets Android 12 or later. */
        const val WindowMillis = 10 * 60 * 1_000L
    }
}
