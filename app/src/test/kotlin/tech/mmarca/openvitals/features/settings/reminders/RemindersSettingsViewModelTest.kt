package tech.mmarca.openvitals.features.settings.reminders

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.healthcalculations.model.CycleReminderVisibility
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.data.repository.contract.FakePreferences
import tech.mmarca.openvitals.data.repository.contract.FakeVisitReminderRepository
import tech.mmarca.openvitals.domain.medical.ReminderLeadUnit
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.VisitReminderLead
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.model.HydrationReminderConfig
import tech.mmarca.openvitals.domain.model.MindfulnessReminderConfig
import tech.mmarca.openvitals.domain.model.PillPlan
import tech.mmarca.openvitals.features.cycle.reminders.FakeCycleReminderSettings
import tech.mmarca.openvitals.features.hydration.reminders.FakeHydrationReminderSettings
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan
import tech.mmarca.openvitals.features.medications.reminders.FakeMedicationReminderSettings
import tech.mmarca.openvitals.features.mindfulness.reminders.FakeMindfulnessReminderSettings
import tech.mmarca.openvitals.util.MainDispatcherRule

/** Settings → Reminders: each kind's switch and settings, stored where its reminders read them. */
class RemindersSettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val today = LocalDate.of(2026, 3, 10)
    private val medications = FakeMedicationReminderSettings()
    private val medicationRepository = FakeMedicationRepository()
    private val hydration = FakeHydrationReminderSettings(HydrationReminderConfig(intervalMinutes = 120))
    private val mindfulness = FakeMindfulnessReminderSettings(MindfulnessReminderConfig(reminderTime = LocalTime.of(17, 0)))
    private val cycle = FakeCycleReminderSettings()
    private val preferences = FakePreferences()
    private val visits = FakeVisitReminderRepository()
    private var canNotify = true

    private fun viewModel() = RemindersSettingsViewModel(
        medications = medications,
        medicationRepository = medicationRepository,
        hydration = hydration,
        mindfulness = mindfulness,
        cycle = cycle,
        cyclePreferences = preferences,
        visits = visits,
        canNotify = { canNotify },
        clock = { ZonedDateTime.of(today, LocalTime.NOON, ZoneId.of("Europe/Madrid")) },
    )

    @Test
    fun `the medication reminders show once there is a medication, and the late count only while they are on`() = runTest {
        medications.late = 3
        assertThat(viewModel().uiState.value.medications).isNull()

        medicationRepository.stored["met"] = plan("met", "Metformin")
        val viewModel = viewModel()
        val rows = listOf(MedicationReminderRow("met", "Metformin", on = true))
        assertThat(viewModel.uiState.value.medications).isEqualTo(MedicationRemindersState(enabled = false, followUp = true, late = 0, medications = rows))

        viewModel.setMedicationRemindersEnabled(true)
        viewModel.setMedicationFollowUp(false)
        viewModel.refresh()

        assertThat(medications.on).isTrue()
        assertThat(medications.followUpOn).isFalse()
        assertThat(viewModel.uiState.value.medications).isEqualTo(MedicationRemindersState(enabled = true, followUp = false, late = 3, medications = rows))
    }

    @Test
    fun `each medication with doses due has its own switch, on until it is turned off`() = runTest {
        medicationRepository.stored["met"] = plan("met", "Metformin")
        medicationRepository.stored["ibu"] = plan("ibu", "Ibuprofen", ScheduleRule.AsNeeded, asNeededQuantity = 1.0)
        medicationRepository.stored["ator"] = plan("ator", "Atorvastatin")
        medications.muted += "ator"
        val viewModel = viewModel()

        assertThat(viewModel.uiState.value.medications?.medications).containsExactly(
            MedicationReminderRow("ator", "Atorvastatin", on = false),
            MedicationReminderRow("met", "Metformin", on = true),
        ).inOrder()
        viewModel.setMedicationReminders("ator", on = true)

        assertThat(medications.muted).isEmpty()
        assertThat(viewModel.uiState.value.medications?.medications?.map { it.on }).containsExactly(true, true)
    }

    @Test
    fun `hydration and mindfulness store what is switched, normalized, and the interval stays in its bounds`() = runTest {
        val viewModel = viewModel()

        viewModel.setHydrationRemindersEnabled(true)
        viewModel.increaseHydrationInterval()
        viewModel.setHydrationStart(LocalTime.of(6, 30, 12))
        viewModel.setMindfulnessRemindersEnabled(true)
        viewModel.setMindfulnessTime(LocalTime.of(18, 30))

        assertThat(hydration.updates.last()).isEqualTo(
            HydrationReminderConfig(enabled = true, intervalMinutes = 150, activeStartTime = LocalTime.of(6, 30)),
        )
        assertThat(viewModel.uiState.value.hydration).isEqualTo(hydration.config())
        assertThat(mindfulness.config()).isEqualTo(MindfulnessReminderConfig(enabled = true, reminderTime = LocalTime.of(18, 30)))
        repeat(10) { viewModel.increaseHydrationInterval() }
        assertThat(hydration.config().intervalMinutes).isEqualTo(HydrationReminderConfig.MaxIntervalMinutes)
        repeat(10) { viewModel.decreaseHydrationInterval() }
        assertThat(hydration.config().intervalMinutes).isEqualTo(HydrationReminderConfig.MinIntervalMinutes)
    }

    @Test
    fun `the cycle reminders store each choice, and the pill reminder is part of the pill scheme`() = runTest {
        preferences.setPillPlan(PillPlan(enabled = true, packStart = today, reminderEnabled = false))
        val viewModel = viewModel()

        viewModel.setCycleRemindersEnabled(true)
        viewModel.setDailyCheckIn(true)
        viewModel.setVisibility(CycleReminderVisibility.CUSTOM)
        viewModel.setCustomTitle("Hello")
        val replans = cycle.applied
        viewModel.setPillReminder(true)
        viewModel.setPillReminderTime(LocalTime.of(21, 0))

        assertThat(cycle.config().enabled).isTrue()
        assertThat(cycle.config().dailyCheckInEnabled).isTrue()
        assertThat(cycle.config().visibility).isEqualTo(CycleReminderVisibility.CUSTOM)
        assertThat(cycle.config().customTitle).isEqualTo("Hello")
        // The scheme keeps its days; the reminder rides on it, stamped so the newer edit wins a sync.
        val pill = preferences.pillPlan()
        assertThat(listOf(pill.enabled, pill.reminderEnabled)).containsExactly(true, true)
        assertThat(pill.reminderTime).isEqualTo(LocalTime.of(21, 0))
        assertThat(pill.updatedAt).isNotEqualTo(Instant.EPOCH)
        assertThat(cycle.applied).isEqualTo(replans + 2)
        assertThat(viewModel.uiState.value.pill).isEqualTo(pill)
    }

    @Test
    fun `visits list the reminders still to come, soonest first`() = runTest {
        val lead = VisitReminderLead(2, ReminderLeadUnit.WEEKS)
        val stamp = Instant.parse("2026-03-01T09:00:00Z")
        listOf(
            VisitReminder("later", lead, today.plusDays(20), stamp, repeatMonths = 6),
            VisitReminder("sooner", lead, today.plusDays(2), stamp),
            VisitReminder("shown", lead, today.plusDays(1), stamp, notifiedAt = stamp),
            VisitReminder("past", lead, today.minusDays(1), stamp),
            VisitReminder("repeat-only", null, null, stamp, repeatMonths = 12),
        ).forEach { visits.stored[it.visitId] = it }

        val rows = viewModel().uiState.value.visits

        assertThat(rows).containsExactly(
            VisitReminderRow("sooner", today.plusDays(2), null),
            VisitReminderRow("later", today.plusDays(20), 6),
        ).inOrder()
    }

    @Test
    fun `the permission is read again on return, and an answer to the prompt shows at once`() = runTest {
        canNotify = false
        val viewModel = viewModel()
        assertThat(viewModel.uiState.value.canNotify).isFalse()

        viewModel.onPermissionResult(granted = true)
        assertThat(viewModel.uiState.value.canNotify).isTrue()

        canNotify = false
        viewModel.refresh()
        assertThat(viewModel.uiState.value.canNotify).isFalse()
    }
}
