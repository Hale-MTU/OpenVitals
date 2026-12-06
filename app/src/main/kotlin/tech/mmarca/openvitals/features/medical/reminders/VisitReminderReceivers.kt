package tech.mmarca.openvitals.features.medical.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import tech.mmarca.openvitals.core.reminders.RestorableScheduleActions

/** The alarm for the next visit reminder. */
@AndroidEntryPoint
class VisitReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: VisitReminderController

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ActionAlarm) return
        val pendingResult = goAsync()
        controller.handleAlarm { pendingResult.finish() }
    }

    internal companion object {
        const val ActionAlarm = "tech.mmarca.openvitals.action.VISIT_REMINDER_ALARM"
    }
}

/** A restart, an update or a change of clock drops the alarm: it is armed again from what is stored. */
@AndroidEntryPoint
class VisitReminderBootReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: VisitReminderController

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in RestorableScheduleActions) return
        val pendingResult = goAsync()
        controller.restoreSchedule { pendingResult.finish() }
    }
}
