package tech.mmarca.openvitals.features.hydration.reminders

import tech.mmarca.openvitals.core.reminders.RestorableScheduleActions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class HydrationReminderBootReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: HydrationReminderController

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in RestorableScheduleActions) return
        val pendingResult = goAsync()
        controller.restoreSchedule {
            pendingResult.finish()
        }
    }
}
