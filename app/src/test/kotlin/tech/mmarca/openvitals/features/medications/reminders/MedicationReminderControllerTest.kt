package tech.mmarca.openvitals.features.medications.reminders

import com.google.common.truth.Truth.assertThat
import io.mockk.every
import android.util.Log
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import java.time.Instant
import java.time.ZonedDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationPreferences
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.MedicationSupply
import tech.mmarca.openvitals.domain.medication.ReminderPrompt
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.SupplyLeft
import tech.mmarca.openvitals.features.medications.MedicationDoseNutrition
import tech.mmarca.openvitals.features.medications.MedicationTestData.Zone
import tech.mmarca.openvitals.features.medications.MedicationTestData.at
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan
import tech.mmarca.openvitals.util.MainDispatcherRule

/**
 * The controller shows what the planner says, remembers it, and arms the alarm. These tests play
 * the notification shade and the alarm clock and check what reaches each.
 */
class MedicationReminderControllerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeMedicationRepository().apply {
        stored["met"] = plan("met", "Metformin")
        stored["ator"] = plan("ator", "Atorvastatin", ScheduleRule.Daily, at("08:00", quantity = 2.0))
    }
    private val preferences = FakeMedicationPreferences(remindersEnabled = true, remindersSince = time("2026-03-10T00:00").toInstant())
    private val notifications = mockk<MedicationReminderNotificationService>(relaxed = true)
    private val alarms = mockk<MedicationReminderAlarmManager>(relaxed = true)

    /** What is on the notification shade: slot to the medications shown, and whether the last post made a sound. */
    private val shade = linkedMapOf<String, List<String>>()
    private val sounds = mutableListOf<String>()

    /** What each notification on the shade was posted with, and every post in order: true for one with a sound. */
    private val contentKeys = mutableMapOf<String, Int>()
    private val posts = mutableListOf<Boolean>()
    private var now = time("2026-03-10T07:00")
    private var permission = true

    /** The doses handed on to nutrition, in order. */
    private val toNutrition = mutableListOf<DoseLog>()

    private fun time(local: String): ZonedDateTime = ZonedDateTime.of(java.time.LocalDateTime.parse(local), Zone)

    private fun controller(): MedicationReminderController {
        every { notifications.show(any(), any(), any()) } answers {
            val prompt = firstArg<ReminderPrompt>()
            shade[prompt.slot.key] = prompt.doses.map { it.medicationId }
            contentKeys[prompt.slot.key] = prompt.contentKey
            posts += secondArg<Boolean>()
            if (secondArg()) sounds += prompt.slot.key
        }
        every { notifications.shownSlots() } answers { contentKeys.filterKeys { it in shade } }
        every { notifications.cancelAllExcept(any()) } answers { shade.keys.retainAll(firstArg<Set<String>>()) }
        val doseNutrition = object : MedicationDoseNutrition {
            override suspend fun logged(dose: DoseLog) {
                toNutrition += dose
            }
        }
        return MedicationReminderController(
            repository,
            preferences,
            notifications,
            alarms,
            mainDispatcherRule.dispatcherProvider,
            canNotify = { permission },
            clock = { now },
            doseNutrition = doseNutrition,
        )
    }

    private fun MedicationReminderController.alarmAt(local: String) {
        now = time(local)
        handleAlarm()
    }

    /** The moment the alarm was last set for. */
    private fun nextAlarm(): Instant {
        val at = mutableListOf<Long>()
        verify { alarms.schedule(capture(at), any()) }
        return Instant.ofEpochMilli(at.last())
    }

    @Test
    fun `before anything is due nothing shows and the alarm is set for the first dose`() = runTest {
        controller().alarmAt("2026-03-10T07:00")

        assertThat(shade).isEmpty()
        assertThat(nextAlarm()).isEqualTo(time("2026-03-10T08:00").toInstant())
        verify { alarms.schedule(any(), time("2026-03-10T07:00").toInstant().toEpochMilli()) }
    }

    @Test
    fun `a dose that comes due is shown with a sound, remembered, and the alarm is set for the follow-up`() = runTest {
        controller().alarmAt("2026-03-10T08:00")

        assertThat(shade).containsExactly("2026-03-10T08:00", listOf("ator", "met"))
        assertThat(sounds).containsExactly("2026-03-10T08:00")
        assertThat(repository.reminderStates.values.map { it.notifiedAt }.distinct()).containsExactly(time("2026-03-10T08:00").toInstant())
        assertThat(nextAlarm()).isEqualTo(time("2026-03-10T08:30").toInstant())
    }

    @Test
    fun `a second look at the same moment leaves the reminder alone, so its pop-up and sound are not taken back`() = runTest {
        val controller = controller()
        // The two alarms a dose is armed with, fired together, and the app opened right after.
        controller.alarmAt("2026-03-10T08:00")
        controller.alarmAt("2026-03-10T08:00")
        controller.restoreSchedule()
        val whileUnchanged = posts.toList()

        repository.log(DoseLog("met", "2026-03-10T08:00", now.toLocalDate(), DoseStatus.TAKEN, updatedAt = now.toInstant()))

        assertThat(whileUnchanged).containsExactly(true)
        // A dose logged in the app changes what the reminder says, so it is posted again, quietly.
        assertThat(posts).containsExactly(true, false).inOrder()
        assertThat(shade).containsExactly("2026-03-10T08:00", listOf("ator"))
    }

    @Test
    fun `a reminder says what is left of a medication whose supply is counted, after the doses taken since`() = runTest {
        val counted = time("2026-03-09T07:00").toInstant()
        repository.stored["met"] = plan("met", "Metformin").let { it.copy(medication = it.medication.copy(supply = MedicationSupply(4.0, counted, remindAt = 3.0))) }
        repository.log(
            DoseLog("met", "2026-03-09T08:00", now.toLocalDate().minusDays(1), DoseStatus.TAKEN, updatedAt = counted, quantity = 1.0, takenAt = counted.plusSeconds(3_600)),
        )
        val prompts = mutableListOf<ReminderPrompt>()
        val controller = controller()

        controller.alarmAt("2026-03-10T08:00")

        verify { notifications.show(capture(prompts), any(), any()) }
        assertThat(prompts.single().doses.associate { it.medicationId to it.supply }).containsExactly("ator", null, "met", SupplyLeft(3.0, isLow = true))
    }

    @Test
    fun `with reminders off, or without the permission, nothing is shown, nothing is armed and nothing is remembered`() = runTest {
        val controller = controller()
        controller.alarmAt("2026-03-10T08:00")

        preferences.remindersEnabled = false
        controller.alarmAt("2026-03-10T08:05")
        val whileOff = shade.toMap()
        preferences.remindersEnabled = true
        permission = false
        controller.alarmAt("2026-03-10T20:00")

        assertThat(whileOff).isEmpty()
        assertThat(shade).isEmpty()
        assertThat(repository.reminderStates.keys.map { it.second }.distinct()).containsExactly("2026-03-10T08:00")
        verify(atLeast = 2) { alarms.cancel() }
    }

    @Test
    fun `a notification that cannot be posted leaves the dose unremembered, and the alarm comes back soon to try again`() = runTest {
        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>()) } returns 0
        val controller = controller()
        every { notifications.show(any(), any(), any()) } throws IllegalStateException("shade")

        controller.alarmAt("2026-03-10T08:00")
        val retry = nextAlarm()
        every { notifications.show(any(), any(), any()) } answers { sounds += firstArg<ReminderPrompt>().slot.key }
        controller.alarmAt("2026-03-10T08:15")

        assertThat(retry).isEqualTo(time("2026-03-10T08:15").toInstant())
        // The second look announces it as a dose that just came due, not as a follow-up to a sound nobody heard.
        assertThat(sounds).containsExactly("2026-03-10T08:00")
        assertThat(repository.reminderStates.values.map { it.notifiedAt }.distinct()).containsExactly(time("2026-03-10T08:15").toInstant())
        unmockkStatic(Log::class)
    }

    @Test
    fun `a read that fails once does not stop the reminders from looking again`() = runTest {
        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>(), any<Throwable>()) } returns 0
        val controller = controller()

        repository.failure = IllegalStateException("disk")
        controller.alarmAt("2026-03-10T08:00")
        val afterFailure = shade.toMap()
        controller.alarmAt("2026-03-10T08:01")

        assertThat(afterFailure).isEmpty()
        assertThat(shade.keys).containsExactly("2026-03-10T08:00")
        unmockkStatic(Log::class)
    }

    @Test
    fun `Taken logs the dose of the slot the button names, a day late and all, and only the medications it showed`() = runTest {
        val controller = controller()
        controller.alarmAt("2026-03-10T20:00")
        repository.stored["new"] = plan("new", "Added since", ScheduleRule.Daily, at("20:00"))

        now = time("2026-03-11T00:10")
        controller.handleAction(MedicationReminderAction.TAKEN, "2026-03-10T20:00", listOf("met"))

        val log = repository.logs.getValue("met" to "2026-03-10T20:00")
        assertThat(log.status).isEqualTo(DoseStatus.TAKEN)
        assertThat(log.date).isEqualTo(time("2026-03-10T20:00").toLocalDate())
        assertThat(log.quantity).isEqualTo(1.0)
        assertThat(log.takenAt).isEqualTo(time("2026-03-11T00:10").toInstant())
        assertThat(repository.logs.keys).containsExactly("met" to "2026-03-10T20:00")
        assertThat(shade).doesNotContainKey("2026-03-10T20:00")
    }

    @Test
    fun `a button does not overwrite what was said in the app since the reminder came, and only what it wrote reaches nutrition`() = runTest {
        val controller = controller()
        controller.alarmAt("2026-03-10T08:00")
        repository.log(DoseLog("met", "2026-03-10T08:00", now.toLocalDate(), DoseStatus.SKIPPED, updatedAt = now.toInstant()))

        controller.handleAction(MedicationReminderAction.TAKEN, "2026-03-10T08:00", listOf("ator", "met"))

        assertThat(repository.logs.getValue("met" to "2026-03-10T08:00").status).isEqualTo(DoseStatus.SKIPPED)
        assertThat(repository.logs.getValue("ator" to "2026-03-10T08:00").status).isEqualTo(DoseStatus.TAKEN)
        assertThat(repository.logs.getValue("ator" to "2026-03-10T08:00").quantity).isEqualTo(2.0)
        assertThat(toNutrition).containsExactly(repository.logs.getValue("ator" to "2026-03-10T08:00"))
        assertThat(shade).isEmpty()
    }

    @Test
    fun `Skip writes a skip with no time and no amount, and nothing for nutrition`() = runTest {
        val controller = controller()
        controller.alarmAt("2026-03-10T08:00")

        controller.handleAction(MedicationReminderAction.SKIPPED, "2026-03-10T08:00", listOf("met"))

        val log = repository.logs.getValue("met" to "2026-03-10T08:00")
        assertThat(log.status).isEqualTo(DoseStatus.SKIPPED)
        assertThat(listOf(log.quantity, log.takenAt, log.zoneOffsetSeconds)).containsExactly(null, null, null)
        assertThat(toNutrition).isEmpty()
        // The other medication due with it is still there, and makes no new sound.
        assertThat(shade).containsExactly("2026-03-10T08:00", listOf("ator"))
        assertThat(sounds).hasSize(1)
    }

    @Test
    fun `a snooze takes the prompt off, sets the alarm ten minutes on, and brings it back with a sound`() = runTest {
        val controller = controller()
        controller.alarmAt("2026-03-10T08:00")

        now = time("2026-03-10T08:02")
        controller.handleAction(MedicationReminderAction.SNOOZE, "2026-03-10T08:00", listOf("ator", "met"))
        val hidden = shade.toMap()
        val wake = nextAlarm()
        controller.alarmAt("2026-03-10T08:12")

        assertThat(hidden).isEmpty()
        assertThat(wake).isEqualTo(time("2026-03-10T08:12").toInstant())
        assertThat(shade.keys).containsExactly("2026-03-10T08:00")
        assertThat(sounds).hasSize(2)
    }

    @Test
    fun `a dose logged on the screen takes its reminder off without anyone telling the reminders`() = runTest {
        val controller = controller()
        controller.alarmAt("2026-03-10T08:00")

        repository.log(DoseLog("met", "2026-03-10T08:00", now.toLocalDate(), DoseStatus.TAKEN, updatedAt = now.toInstant()))
        repository.log(DoseLog("ator", "2026-03-10T08:00", now.toLocalDate(), DoseStatus.TAKEN, updatedAt = now.toInstant()))

        assertThat(shade).isEmpty()
        assertThat(sounds).hasSize(1)
    }

    @Test
    fun `a reminder swiped away stays away on the next look, and comes back quietly after a restart`() = runTest {
        val controller = controller()
        controller.alarmAt("2026-03-10T08:00")
        shade.clear()

        now = time("2026-03-10T08:05")
        controller.restoreSchedule(repost = false)
        val afterForeground = shade.toMap()
        controller.restoreSchedule(repost = true)

        assertThat(afterForeground).isEmpty()
        assertThat(shade.keys).containsExactly("2026-03-10T08:00")
        assertThat(sounds).hasSize(1)
    }

    @Test
    fun `turning reminders on starts the watch then, so a dose from before is not announced`() = runTest {
        preferences.remindersEnabled = false
        preferences.remindersSince = null
        val controller = controller()

        now = time("2026-03-10T08:10")
        controller.setEnabled(true)
        val afterOn = shade.toMap()
        controller.alarmAt("2026-03-10T20:00")

        assertThat(preferences.remindersSince).isEqualTo(time("2026-03-10T08:10").toInstant())
        assertThat(afterOn).isEmpty()
        assertThat(shade.keys).containsExactly("2026-03-10T20:00")
        controller.setEnabled(false)
        assertThat(preferences.remindersSince).isNull()
        assertThat(shade).isEmpty()
    }

    @Test
    fun `the late count holds the doses of the last week announced late or never, since reminders were on`() = runTest {
        val controller = controller()
        assertThat(controller.lateOrMissedLastWeek()).isEqualTo(0)

        // The phone was off through the morning: 08:00 is past its four hours when the alarm comes.
        controller.alarmAt("2026-03-10T12:30")
        controller.alarmAt("2026-03-10T20:00")

        // Two medications were due at 08:00 and never announced; 20:00 came on time.
        assertThat(controller.lateOrMissedLastWeek()).isEqualTo(2)
        preferences.remindersSince = null
        assertThat(controller.lateOrMissedLastWeek()).isEqualTo(0)
    }

    @Test
    fun `a restart forgets states older than the planner will ever ask for, and no newer one`() = runTest {
        val controller = controller()
        controller.alarmAt("2026-03-10T08:00")

        now = time("2026-03-19T09:00")
        controller.restoreSchedule(repost = true)
        val kept = repository.reminderStates.keys.map { it.second }.toSet()
        now = time("2026-03-21T09:00")
        controller.restoreSchedule(repost = true)

        assertThat(kept).contains("2026-03-10T08:00")
        assertThat(repository.reminderStates.keys.map { it.second }).doesNotContain("2026-03-10T08:00")
    }
}
