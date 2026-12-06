package tech.mmarca.openvitals.core.reminders

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openvitals.features.hydration.reminders.ChannelId as HydrationChannelId
import tech.mmarca.openvitals.features.hydration.reminders.NotificationId as HydrationNotificationId
import tech.mmarca.openvitals.features.medical.reminders.VisitReminderAlarmManager
import tech.mmarca.openvitals.features.medical.reminders.VisitReminderNotificationService
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderAlarmManager
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderNotificationService
import tech.mmarca.openvitals.features.mindfulness.reminders.ChannelId as MindfulnessChannelId
import tech.mmarca.openvitals.features.mindfulness.reminders.NotificationId as MindfulnessNotificationId

/** Every reminder feature is listed here so the uniqueness guards cover it. */
class ReminderNotificationSpecTest {

    private val allNotificationIds = listOf(
        HydrationNotificationId, MindfulnessNotificationId, MedicationReminderNotificationService.NotificationId,
        VisitReminderNotificationService.NotificationId,
    )
    private val allChannelIds = listOf(
        HydrationChannelId, MindfulnessChannelId, MedicationReminderNotificationService.ChannelId,
        VisitReminderNotificationService.ChannelId,
    )

    @Test
    fun `the medication reminders' request codes are their own, each one`() {
        val codes = listOf(
            MedicationReminderAlarmManager.RequestWhileIdle,
            MedicationReminderAlarmManager.RequestWindow,
            MedicationReminderNotificationService.RequestOpenApp,
            MedicationReminderNotificationService.RequestTaken,
            MedicationReminderNotificationService.RequestSkipped,
            MedicationReminderNotificationService.RequestSnooze,
        )

        assertEquals(codes.size, codes.toSet().size)
        // The ids the other reminders and the long-running work already use.
        assertEquals(emptySet<Int>(), codes.toSet() intersect setOf(2041, 4027, 4071, 4072, 4081, 4082, 4091, 4092, 4120, 4121, 4122, 4123))
    }

    @Test
    fun `the visit reminders' request codes are their own`() {
        val codes = setOf(VisitReminderAlarmManager.RequestAlarm, VisitReminderNotificationService.RequestOpenVisit)

        assertEquals(2, codes.size)
        assertEquals(
            emptySet<Int>(),
            codes intersect setOf(2041, 4027, 4071, 4072, 4081, 4082, 4091, 4092, 4120, 4121, 4122, 4123, 4130, 4131, 4132, 4133, 4134, 4135),
        )
    }

    @Test
    fun `base notification ids are unique across reminder features`() {
        assertEquals(allNotificationIds.size, allNotificationIds.toSet().size)
    }

    @Test
    fun `channel ids are unique across reminder features`() {
        assertEquals(allChannelIds.size, allChannelIds.toSet().size)
    }
}
