package tech.mmarca.openvitals.core.performance

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import tech.mmarca.openvitals.features.cycle.reminders.CycleReminderController
import tech.mmarca.openvitals.features.hydration.reminders.HydrationReminderController
import tech.mmarca.openvitals.features.medical.reminders.VisitReminderController
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderController
import tech.mmarca.openvitals.features.mindfulness.reminders.MindfulnessReminderController

/**
 * Foregrounding re-plans every reminder schedule. A reminder firing without `POST_NOTIFICATIONS`
 * cancels its own alarm and never reschedules, and Android auto-revokes that permission.
 * Every call must happen even when an earlier one throws.
 */
class ReminderRestoreBootstrapTest {

    private val hydration = mockk<HydrationReminderController>(relaxed = true)
    private val mindfulness = mockk<MindfulnessReminderController>(relaxed = true)
    private val cycle = mockk<CycleReminderController>(relaxed = true)
    private val medication = mockk<MedicationReminderController>(relaxed = true)
    private val visit = mockk<VisitReminderController>(relaxed = true)

    @Test
    fun `coming to the foreground restores every schedule`() {
        bootstrap().onStart(mockk(relaxed = true))

        verify(exactly = 1) { hydration.restoreSchedule(any()) }
        verify(exactly = 1) { mindfulness.restoreSchedule(any()) }
        verify(exactly = 1) { cycle.restoreSchedule(any()) }
        // Coming to the foreground does not put back a reminder the user swiped away.
        verify(exactly = 1) { medication.restoreSchedule(repost = false, onComplete = any()) }
    }

    @Test
    fun `a controller that throws does not starve the others`() {
        every { hydration.restoreSchedule(any()) } throws IllegalStateException("no alarm manager")
        every { mindfulness.restoreSchedule(any()) } throws IllegalStateException("no alarm manager")
        every { cycle.restoreSchedule(any()) } throws IllegalStateException("no alarm manager")

        bootstrap().onStart(mockk(relaxed = true))

        verify(exactly = 1) { cycle.restoreSchedule(any()) }
        verify(exactly = 1) { medication.restoreSchedule(any(), any()) }
        // In the foreground the visit reminders may check their visits.
        verify(exactly = 1) { visit.restoreSchedule(checkVisits = true, any()) }
    }

    @Test
    fun `every foreground restores again, because the alarm may have been lost since`() {
        // A force-stop or auto-revoke can happen between any two foregrounds, so this is not once per process.
        val bootstrap = bootstrap()
        val owner = mockk<androidx.lifecycle.LifecycleOwner>(relaxed = true)

        bootstrap.onStart(owner)
        bootstrap.onStart(owner)

        verify(exactly = 2) { hydration.restoreSchedule(any()) }
        verify(exactly = 2) { mindfulness.restoreSchedule(any()) }
        verify(exactly = 2) { cycle.restoreSchedule(any()) }
    }

    private fun bootstrap() = ReminderRestoreBootstrap(
        hydrationReminderController = hydration,
        mindfulnessReminderController = mindfulness,
        cycleReminderController = cycle,
        medicationReminderController = medication,
        visitReminderController = visit,
    )
}
