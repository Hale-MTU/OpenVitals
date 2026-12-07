package tech.mmarca.openvitals.features.medical.reminders

import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.FakeVisitReminderRepository
import tech.mmarca.openvitals.domain.medical.ReminderLeadUnit
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.VisitReminderLead
import tech.mmarca.openvitals.util.MainDispatcherRule

/** The controller shows what the schedule says is due, once, and keeps the alarm on the next one. */
class VisitReminderControllerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val zone = ZoneId.of("Europe/Madrid")
    private val repository = FakeVisitReminderRepository()
    private val notifications = mockk<VisitReminderNotificationService>(relaxed = true)
    private val alarms = mockk<VisitReminderAlarmManager>(relaxed = true)
    private val setAt = Instant.parse("2026-09-01T10:00:00Z")
    private val month = VisitReminderLead(1, ReminderLeadUnit.MONTHS)
    private var now: ZonedDateTime = at("2026-09-01T12:00:00")
    private var canNotify = true
    private var planned: Set<String>? = null
    private var asked = 0
    private val repeatsPlanned = mutableListOf<LocalDate>()

    private fun at(text: String): ZonedDateTime = ZonedDateTime.of(java.time.LocalDateTime.parse(text), zone)

    private fun controller() = VisitReminderController(
        repository = repository,
        notifications = notifications,
        alarms = alarms,
        dispatcherProvider = mainDispatcherRule.dispatcherProvider,
        canNotify = { canNotify },
        plannedVisits = { asked++; planned },
        planRepeats = { today, _ -> repeatsPlanned += today },
        clock = { now },
    )

    private fun reminder(id: String, visit: LocalDate) = VisitReminder.of(id, visit, month, setAt)

    @Test
    fun `a reminder set in the form arms the alarm for its morning without being told`() = runTest {
        controller()

        repository.save(reminder("v1", LocalDate.of(2027, 3, 15)))

        verify { alarms.schedule(at("2027-02-15T09:00:00").toInstant().toEpochMilli()) }
        verify(exactly = 0) { notifications.show(any()) }
    }

    @Test
    fun `the alarm shows what is due once and moves on to the next`() = runTest {
        repository.stored["v1"] = reminder("v1", LocalDate.of(2027, 3, 15))
        repository.stored["v2"] = reminder("v2", LocalDate.of(2027, 6, 1))
        val controller = controller()
        now = at("2027-02-15T09:00:30")

        controller.handleAlarm()
        controller.handleAlarm()

        verify(exactly = 1) { notifications.show("v1") }
        verify(exactly = 0) { notifications.show("v2") }
        assertThat(repository.stored["v1"]?.notifiedAt).isEqualTo(now.toInstant())
        verify { alarms.schedule(at("2027-05-01T09:00:00").toInstant().toEpochMilli()) }
    }

    @Test
    fun `without the permission nothing is shown or marked, and the reminder comes once it is granted`() = runTest {
        repository.stored["v1"] = reminder("v1", LocalDate.of(2027, 3, 15))
        val controller = controller()
        now = at("2027-02-16T08:00:00")
        canNotify = false

        controller.restoreSchedule()

        verify { alarms.cancel() }
        verify(exactly = 0) { notifications.show(any()) }
        assertThat(repository.stored["v1"]?.notifiedAt).isNull()

        canNotify = true
        controller.restoreSchedule()

        verify(exactly = 1) { notifications.show("v1") }
    }

    @Test
    fun `a reminder that could not be posted is not remembered as shown`() = runTest {
        repository.stored["v1"] = reminder("v1", LocalDate.of(2027, 3, 15))
        every { notifications.show("v1") } throws IllegalStateException("refused")
        val controller = controller()
        now = at("2027-02-15T10:00:00")

        controller.handleAlarm()

        assertThat(repository.stored["v1"]?.notifiedAt).isNull()
    }

    @Test
    fun `in the foreground a reminder whose visit is gone or no longer planned is removed, and one that cannot be checked is kept`() = runTest {
        repository.stored["kept"] = reminder("kept", LocalDate.of(2027, 3, 15))
        repository.stored["gone"] = reminder("gone", LocalDate.of(2027, 4, 15))
        val controller = controller()

        // Nothing can be said of the visits: both stay.
        planned = null
        controller.restoreSchedule(checkVisits = true)
        assertThat(repository.stored.values.filter { it.isRemoved }).isEmpty()

        planned = setOf("kept")
        controller.restoreSchedule(checkVisits = true)

        assertThat(repository.stored["gone"]?.isRemoved).isTrue()
        assertThat(repository.stored["kept"]?.isRemoved).isFalse()
        verify { notifications.cancel("gone") }
    }

    @Test
    fun `a restart arms the alarm again without reading any visit`() = runTest {
        repository.stored["v1"] = reminder("v1", LocalDate.of(2027, 3, 15))
        val controller = controller()

        controller.restoreSchedule()
        controller.handleAlarm()

        assertThat(asked).isEqualTo(0)
        assertThat(repeatsPlanned).isEmpty()
        verify { alarms.schedule(at("2027-02-15T09:00:00").toInstant().toEpochMilli()) }
    }

    @Test
    fun `in the foreground repeats are planned from today, and a visit no longer planned keeps its repeat but not its reminder`() = runTest {
        repository.stored["seen"] = VisitReminder.of("seen", LocalDate.of(2027, 3, 15), month, setAt, repeatMonths = 12)
        val controller = controller()
        planned = emptySet()

        controller.restoreSchedule(checkVisits = true)

        assertThat(repeatsPlanned).containsExactly(LocalDate.of(2026, 9, 1))
        val kept = repository.stored["seen"]
        assertThat(kept?.hasReminder).isFalse()
        assertThat(kept?.repeatMonths).isEqualTo(12)
        verify { notifications.cancel("seen") }
    }
}
