package tech.mmarca.openvitals.features.medications

import com.google.common.truth.Truth.assertThat
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.data.repository.contract.FakePreferences
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationPreferences
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.Medication
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.archived
import tech.mmarca.openvitals.domain.medication.firstSchedule
import tech.mmarca.openvitals.features.medications.MedicationTestData.Now
import tech.mmarca.openvitals.features.medications.MedicationTestData.Today
import tech.mmarca.openvitals.features.medications.MedicationTestData.Zone
import tech.mmarca.openvitals.features.medications.MedicationTestData.at
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan
import tech.mmarca.openvitals.features.medications.reminders.FakeMedicationReminderSettings
import tech.mmarca.openvitals.util.MainDispatcherRule

/** The day's doses and what a tap on each writes; a longer period's counts; the lists of medications. */
class MedicationsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeMedicationRepository().apply {
        listOf(
            plan("met", "Metformin"),
            plan("ator", "Atorvastatin", ScheduleRule.Daily, at("20:00", quantity = 2.0)),
            plan("ibu", "Ibuprofen", ScheduleRule.AsNeeded, asNeededQuantity = 2.0),
        ).forEach { stored[it.medication.id] = it }
    }
    private val preferences = FakePreferences()
    private val medicationPreferences = FakeMedicationPreferences()
    private val reminders = FakeMedicationReminderSettings()
    private var ids = 0

    /** The doses handed on to nutrition, in order. */
    private val toNutrition = mutableListOf<DoseLog>()

    private fun viewModel() = MedicationsViewModel(
        repository = repository,
        periodPreferences = preferences,
        preferences = medicationPreferences,
        reminders = reminders,
        dispatchers = mainDispatcherRule.dispatcherProvider,
        initialDate = null,
        clock = { Now },
        newId = { "id-${++ids}" },
        doseNutrition = object : MedicationDoseNutrition {
            override suspend fun logged(dose: DoseLog) {
                toNutrition += dose
            }
        },
    )

    private fun MedicationsViewModel.dose(medicationId: String, time: String) =
        uiState.value.display.groups.single { it.time == LocalTime.parse(time) }.doses.single { it.medicationId == medicationId }

    @Test
    fun `a day shows its doses by time, the past one not logged and the later ones upcoming`() = runTest {
        val display = viewModel().uiState.value.display

        assertThat(display.groups.map { group -> group.time to group.doses.map { it.name to it.standing } }).containsExactly(
            LocalTime.of(8, 0) to listOf("Metformin" to DoseStanding.NOT_LOGGED),
            LocalTime.of(20, 0) to listOf("Atorvastatin" to DoseStanding.UPCOMING, "Metformin" to DoseStanding.UPCOMING),
        ).inOrder()
        assertThat(display.groups.map { it.canLogAll }).containsExactly(false, true).inOrder()
        assertThat(display.asNeeded.map { Triple(it.name, it.offeredQuantity, it.takenCount) }).containsExactly(Triple("Ibuprofen", 2.0, 0))
        assertThat(display.medications.map { it.name }).containsExactly("Atorvastatin", "Ibuprofen", "Metformin").inOrder()
        assertThat(display.medications.first().nextDose?.key).isEqualTo("2026-03-10T20:00")
        assertThat(display.nextDose).isEqualTo(LocalTime.of(20, 0))
    }

    @Test
    fun `taking a dose writes it for its slot and day, with the amount and the time on this clock, and hands it to nutrition`() = runTest {
        val viewModel = viewModel()

        viewModel.take(viewModel.dose("ator", "20:00"))

        val log = repository.logs.getValue("ator" to "2026-03-10T20:00")
        assertThat(log.status).isEqualTo(DoseStatus.TAKEN)
        assertThat(log.date).isEqualTo(Today)
        assertThat(log.quantity).isEqualTo(2.0)
        assertThat(log.takenAt).isEqualTo(Now.toInstant())
        assertThat(log.zoneOffsetSeconds).isEqualTo(3600)
        assertThat(toNutrition).containsExactly(log)
        // The screen read again when the repository announced the write.
        assertThat(viewModel.dose("ator", "20:00").standing).isEqualTo(DoseStanding.TAKEN)
    }

    @Test
    fun `one tap on a dose of a day before, or on one due before its medication was added, says it was taken when due`() = runTest {
        // Added half an hour ago, after its 08:00 dose.
        repository.stored["d3"] = MedicationPlan(
            Medication(id = "d3", name = "Vitamin D3", startDate = Today, createdAt = Now.toInstant(), updatedAt = Now.toInstant()),
            listOf(firstSchedule(Today, ScheduleRule.Daily, listOf(at("08:00")), now = Now.toLocalDateTime().minusMinutes(30))),
        )
        val viewModel = viewModel()
        val early = viewModel.dose("d3", "08:00")

        viewModel.take(early)
        viewModel.selectDay(Today.minusDays(1))
        viewModel.take(viewModel.dose("met", "20:00"))

        assertThat(early.standing).isEqualTo(DoseStanding.EARLY)
        assertThat(repository.logs.getValue("d3" to "2026-03-10T08:00").takenAt).isEqualTo(Today.atTime(8, 0).atZone(Zone).toInstant())
        assertThat(repository.logs.getValue("met" to "2026-03-09T20:00").takenAt)
            .isEqualTo(Today.minusDays(1).atTime(20, 0).atZone(Zone).toInstant())
    }

    @Test
    fun `a skip says nothing was taken, and undo takes back either word and leaves the row`() = runTest {
        val viewModel = viewModel()

        viewModel.skip(viewModel.dose("met", "08:00"))
        val skipped = repository.logs.getValue("met" to "2026-03-10T08:00")
        viewModel.undo(viewModel.dose("met", "08:00"))

        assertThat(skipped.status).isEqualTo(DoseStatus.SKIPPED)
        assertThat(listOf(skipped.quantity, skipped.takenAt, skipped.zoneOffsetSeconds)).containsExactly(null, null, null)
        assertThat(repository.logs.getValue("met" to "2026-03-10T08:00").status).isEqualTo(DoseStatus.CLEARED)
        assertThat(viewModel.dose("met", "08:00").standing).isEqualTo(DoseStanding.NOT_LOGGED)
        // Nutrition hears both, so a record a taken dose wrote goes when the dose is taken back.
        assertThat(toNutrition.map { it.status }).containsExactly(DoseStatus.SKIPPED, DoseStatus.CLEARED).inOrder()
    }

    @Test
    fun `log all takes the doses nothing was said of and leaves a skipped one skipped`() = runTest {
        val viewModel = viewModel()
        viewModel.skip(viewModel.dose("met", "20:00"))

        viewModel.takeAll(viewModel.uiState.value.display.groups.single { it.time == LocalTime.of(20, 0) })

        assertThat(repository.logs.getValue("met" to "2026-03-10T20:00").status).isEqualTo(DoseStatus.SKIPPED)
        assertThat(repository.logs.getValue("ator" to "2026-03-10T20:00").status).isEqualTo(DoseStatus.TAKEN)
    }

    @Test
    fun `a dose taken as needed is a row of its own each time, on the day shown`() = runTest {
        val viewModel = viewModel()
        val row = viewModel.uiState.value.display.asNeeded.single()

        viewModel.logAsNeeded(row)
        viewModel.logAsNeeded(row)
        // A day before has no "now": the screen asks for the time there, and one tap writes nothing.
        viewModel.selectDay(Today.minusDays(1))
        viewModel.logAsNeeded(viewModel.uiState.value.display.asNeeded.single())

        assertThat(repository.logs.keys.map { it.second }).containsExactly("x-id-1", "x-id-2").inOrder()
        assertThat(repository.logs.values.map { it.date }).containsExactly(Today, Today)
        assertThat(repository.logs.values.map { it.quantity }.distinct()).containsExactly(2.0)
        assertThat(repository.logs.values.map { it.takenAt }.distinct()).containsExactly(Now.toInstant())
        viewModel.selectDay(Today)
        assertThat(viewModel.uiState.value.display.asNeeded.single().takenCount).isEqualTo(2)
        // Its doses show under it, with their times, and not a second time among the other doses.
        assertThat(viewModel.uiState.value.display.asNeeded.single().doses.map { it.scheduled }).containsExactly(false, false)
        assertThat(viewModel.uiState.value.display.beside).isEmpty()
    }

    @Test
    fun `a dose is logged at the time and with the amount the user gives, and one already taken is corrected`() = runTest {
        val viewModel = viewModel()

        viewModel.takeAt(viewModel.dose("met", "08:00"), LocalTime.of(7, 50), 0.5)
        val first = repository.logs.getValue("met" to "2026-03-10T08:00")
        val shown = viewModel.dose("met", "08:00")
        viewModel.takeAt(shown, LocalTime.of(8, 5), 1.0)

        assertThat(first.status).isEqualTo(DoseStatus.TAKEN)
        assertThat(first.takenAt).isEqualTo(Today.atTime(7, 50).atZone(Zone).toInstant())
        assertThat(listOf(first.quantity, first.zoneOffsetSeconds, first.date)).containsExactly(0.5, 3600, Today).inOrder()
        assertThat(listOf(shown.standing, shown.takenTime, shown.quantity)).containsExactly(DoseStanding.TAKEN, LocalTime.of(7, 50), 0.5).inOrder()
        assertThat(viewModel.dose("met", "08:00").takenTime).isEqualTo(LocalTime.of(8, 5))
        assertThat(viewModel.timeNow()).isEqualTo(LocalTime.of(10, 15))
    }

    @Test
    fun `a time still ahead is not logged, and last night's dose taken after midnight keeps its day`() = runTest {
        val viewModel = viewModel()
        val tonight = viewModel.dose("ator", "20:00")

        viewModel.takeAt(tonight, LocalTime.of(19, 0), 2.0)
        viewModel.selectDay(Today.minusDays(1))
        val lastNight = viewModel.dose("ator", "20:00")
        viewModel.takeAt(lastNight, LocalTime.of(0, 30), 2.0)

        assertThat(viewModel.takenAt(tonight, LocalTime.of(19, 0))).isNull()
        // Half past midnight is today's, not the morning before the dose was due.
        assertThat(viewModel.takenAt(lastNight, LocalTime.of(0, 30))).isEqualTo(Today.atTime(0, 30).atZone(Zone))
        val log = repository.logs.values.single()
        assertThat(log.date).isEqualTo(Today.minusDays(1))
        assertThat(log.takenAt).isEqualTo(Today.atTime(0, 30).atZone(Zone).toInstant())
    }

    @Test
    fun `a dose beside the schedule is logged on a day the schedule has none, and shows as also logged`() = runTest {
        repository.stored["vitd"] = plan("vitd", "Vitamin D", ScheduleRule.Weekdays(setOf(DayOfWeek.MONDAY)), at("09:00", quantity = 2.0))
        repository.stored["old"] = plan("old", "Aspirin").archived(Now.toLocalDateTime().minusDays(1), Now.toInstant())
        val viewModel = viewModel()
        val display = viewModel.uiState.value.display

        // Every medication on a schedule can have one, offered with its schedule's amount; the one taken as needed
        // has its own row, and an archived one none.
        assertThat(display.loggable.map { it.name to it.offeredQuantity }).containsExactly(
            "Atorvastatin" to 2.0,
            "Metformin" to 1.0,
            "Vitamin D" to 2.0,
        ).inOrder()
        assertThat(display.groups.flatMap { it.doses }.map { it.medicationId }).doesNotContain("vitd")
        viewModel.logAsNeededAt(display.loggable.last(), Today, LocalTime.of(9, 30), 1.0)

        val log = repository.logs.values.single()
        assertThat(listOf(log.medicationId, log.slot, log.date, log.quantity)).containsExactly("vitd", "x-id-1", Today, 1.0).inOrder()
        val beside = viewModel.uiState.value.display.beside.single()
        assertThat(listOf(beside.name, beside.standing, beside.takenTime)).containsExactly("Vitamin D", DoseStanding.TAKEN, LocalTime.of(9, 30)).inOrder()
    }

    @Test
    fun `a dose beside the schedule is logged on a day before from today's screen, which then shows that day`() = runTest {
        repository.stored["vitd"] = plan("vitd", "Vitamin D", ScheduleRule.Weekdays(setOf(DayOfWeek.MONDAY)), at("09:00", quantity = 2.0))
        val viewModel = viewModel()
        val row = viewModel.uiState.value.display.loggable.single { it.medicationId == "vitd" }
        val yesterday = Today.minusDays(1)

        // Taken yesterday evening and forgotten (#490).
        viewModel.logAsNeededAt(row, yesterday, LocalTime.of(21, 0), 2.0)

        val log = repository.logs.values.single()
        assertThat(listOf(log.medicationId, log.date, log.quantity)).containsExactly("vitd", yesterday, 2.0).inOrder()
        assertThat(log.takenAt).isEqualTo(yesterday.atTime(21, 0).atZone(Zone).toInstant())
        assertThat(viewModel.uiState.value.selectedDate).isEqualTo(yesterday)
        assertThat(viewModel.uiState.value.display.beside.single().takenTime).isEqualTo(LocalTime.of(21, 0))
    }

    @Test
    fun `a dose taken as needed is logged at a time and with an amount given, but not ahead of now`() = runTest {
        val viewModel = viewModel()
        val row = viewModel.uiState.value.display.asNeeded.single()

        viewModel.logAsNeededAt(row, Today, LocalTime.of(9, 0), 1.5)
        viewModel.logAsNeededAt(row, Today, LocalTime.of(11, 0), 1.0)

        val log = repository.logs.values.single()
        assertThat(listOf(log.slot, log.quantity, log.date)).containsExactly("x-id-1", 1.5, Today).inOrder()
        assertThat(log.takenAt).isEqualTo(Today.atTime(9, 0).atZone(Zone).toInstant())
        assertThat(viewModel.asNeededAt(Today, LocalTime.of(11, 0))).isNull()
        assertThat(viewModel.uiState.value.display.asNeeded.single().doses.single().takenTime).isEqualTo(LocalTime.of(9, 0))
    }

    @Test
    fun `a week draws a bar for each of its days, and together they hold the counts`() = runTest {
        val viewModel = viewModel()
        viewModel.take(viewModel.dose("met", "08:00"))

        viewModel.selectRange(TimeRange.WEEK)

        val display = viewModel.uiState.value.display
        assertThat(display.bars.map { it.start }).containsExactlyElementsIn((0L..6L).map { Today.minusDays(1).plusDays(it) }).inOrder()
        assertThat(display.bars.map { it.counts }.take(2)).containsExactly(PeriodCounts(notLogged = 3), PeriodCounts(taken = 1)).inOrder()
        assertThat(display.bars.total()).isEqualTo(display.counts)
    }

    @Test
    fun `a longer period shows counts, by medication and by day, and the screen opens on the day again`() = runTest {
        val viewModel = viewModel()
        viewModel.take(viewModel.dose("met", "08:00"))

        viewModel.selectRange(TimeRange.WEEK)

        val display = viewModel.uiState.value.display
        assertThat(display.groups).isEmpty()
        // Monday held three doses, none logged; today holds the one taken. Tonight's are still ahead.
        assertThat(display.counts).isEqualTo(PeriodCounts(taken = 1, notLogged = 3))
        assertThat(display.byMedication.map { it.name to it.counts }).containsExactly(
            "Atorvastatin" to PeriodCounts(notLogged = 1),
            "Metformin" to PeriodCounts(taken = 1, notLogged = 2),
        ).inOrder()
        assertThat(display.dayCounts.map { it.date }).containsExactly(Today.minusDays(1), Today).inOrder()
        // It is where doses are logged: opened again, it shows the day, whatever was looked at last.
        assertThat(viewModel().uiState.value.selectedRange).isEqualTo(TimeRange.DAY)
    }

    @Test
    fun `an archived medication is listed apart and has nothing more due`() = runTest {
        repository.stored["met"] = repository.stored.getValue("met").archived(Now.toLocalDateTime().minusHours(1), Now.toInstant())

        val display = viewModel().uiState.value.display

        assertThat(display.archived.map { it.name }).containsExactly("Metformin")
        assertThat(display.medications.map { it.name }).containsExactly("Atorvastatin", "Ibuprofen").inOrder()
        assertThat(display.groups.single { it.time == LocalTime.of(20, 0) }.doses.map { it.name }).containsExactly("Atorvastatin")
        assertThat(display.archived.single().nextDose).isNull()
    }

    @Test
    fun `the notice shows until it is dismissed, then never again`() = runTest {
        val first = viewModel()
        assertThat(first.uiState.value.betaNoticeSeen).isFalse()

        first.onBetaNoticeDismissed()

        assertThat(first.uiState.value.betaNoticeSeen).isTrue()
        assertThat(viewModel().uiState.value.betaNoticeSeen).isTrue()
    }

    @Test
    fun `the reminders show as stored, and as Settings left them when the screen comes back`() = runTest {
        reminders.late = 3
        val viewModel = viewModel()
        assertThat(viewModel.uiState.value.remindersEnabled).isFalse()
        assertThat(viewModel.uiState.value.lateReminders).isEqualTo(3)

        reminders.on = true
        viewModel.resume()

        assertThat(viewModel.uiState.value.remindersEnabled).isTrue()
    }

    @Test
    fun `a read that fails shows as an error, and the next one clears it`() = runTest {
        repository.failure = IllegalStateException("disk")
        val viewModel = viewModel()

        assertThat(viewModel.uiState.value.error).isNotNull()
        viewModel.load()

        assertThat(viewModel.uiState.value.error).isNull()
        assertThat(viewModel.uiState.value.display.hasMedications).isTrue()
    }
}
