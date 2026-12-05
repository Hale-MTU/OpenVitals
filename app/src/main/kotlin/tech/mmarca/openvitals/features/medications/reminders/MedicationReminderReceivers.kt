package tech.mmarca.openvitals.features.medications.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import tech.mmarca.openvitals.core.reminders.RestorableScheduleActions

/** What a button on a reminder asks for. */
enum class MedicationReminderAction { TAKEN, SKIPPED, SNOOZE }

/**
 * The alarm, and the three buttons of a reminder. A button's intent names the slot and the
 * medications its notification showed, so what is logged is that dose, whenever the tap comes.
 * Everything it does is in the app's own database: no Health Connect read holds the broadcast.
 */
@AndroidEntryPoint
class MedicationReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: MedicationReminderController

    override fun onReceive(context: Context, intent: Intent) {
        val action = when (intent.action) {
            ActionAlarm -> {
                val pendingResult = goAsync()
                controller.handleAlarm { pendingResult.finish() }
                return
            }
            ActionTaken -> MedicationReminderAction.TAKEN
            ActionSkipped -> MedicationReminderAction.SKIPPED
            ActionSnooze -> MedicationReminderAction.SNOOZE
            else -> return
        }
        val slot = intent.getStringExtra(ExtraSlot) ?: return
        val medicationIds = intent.getStringArrayListExtra(ExtraMedicationIds)?.takeIf { it.isNotEmpty() } ?: return
        val pendingResult = goAsync()
        controller.handleAction(action, slot, medicationIds) { pendingResult.finish() }
    }

    companion object {
        const val ActionAlarm = "tech.mmarca.openvitals.action.MEDICATION_REMINDER_ALARM"
        const val ActionTaken = "tech.mmarca.openvitals.action.MEDICATION_DOSE_TAKEN"
        const val ActionSkipped = "tech.mmarca.openvitals.action.MEDICATION_DOSE_SKIPPED"
        const val ActionSnooze = "tech.mmarca.openvitals.action.MEDICATION_DOSE_SNOOZE"
        const val ExtraSlot = "tech.mmarca.openvitals.extra.MEDICATION_SLOT"
        const val ExtraMedicationIds = "tech.mmarca.openvitals.extra.MEDICATION_IDS"
    }
}

/** A restart and an app update clear the notification shade, so the prompts still worth showing are put back, quietly. */
@AndroidEntryPoint
class MedicationReminderBootReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: MedicationReminderController

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in RestorableScheduleActions) return
        val shadeCleared = intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        val pendingResult = goAsync()
        controller.restoreSchedule(repost = shadeCleared) { pendingResult.finish() }
    }
}
