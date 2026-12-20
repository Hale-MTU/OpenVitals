package tech.mmarca.openvitals.features.medications

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.LocalTime
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsPreferences
import tech.mmarca.openvitals.data.repository.contract.NutritionRepository
import tech.mmarca.openvitals.domain.medication.MedicationSupply
import tech.mmarca.openvitals.domain.medication.SupplyLeft
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.usecase.MedicationRecordState
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.features.medications.MedicationTestData.Now
import tech.mmarca.openvitals.features.medications.MedicationTestData.Today
import tech.mmarca.openvitals.features.medications.MedicationTestData.Zone
import tech.mmarca.openvitals.features.medications.MedicationTestData.at
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan
import tech.mmarca.openvitals.features.medications.reminders.FakeMedicationReminderSettings
import tech.mmarca.openvitals.util.MainDispatcherRule

/** A medication's page: what it shows, and what archive, taking it up again and delete leave behind. */
class MedicationDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeMedicationRepository().apply {
        stored["met"] = plan("met", "Metformin")
        stored["other"] = plan("other", "Atorvastatin", ScheduleRule.Daily, at("09:00"))
        logs["met" to "2026-03-09T08:00"] = DoseLog("met", "2026-03-09T08:00", Today.minusDays(1), DoseStatus.TAKEN, updatedAt = Now.toInstant())
        logs["other" to "2026-03-09T09:00"] = DoseLog("other", "2026-03-09T09:00", Today.minusDays(1), DoseStatus.TAKEN, updatedAt = Now.toInstant())
    }

    private fun detail(id: String? = "met") = MedicationDetailViewModel(repository, id, clock = { Now })

    /** Medical records that hold what they are told to, and remember what was asked of them. */
    private class RecordingMirror(var state: MedicationRecordState) : MedicationRecordMirror {
        val synced = mutableListOf<String>()
        val removed = mutableListOf<String>()
        override val writePermissions: Set<String> = setOf("write-medical")

        override fun request(medicationId: String) = Unit

        override suspend fun sync(medicationId: String): MedicationRecordState = state.also { synced += medicationId }

        override fun requestRemoval(medicationId: String) {
            removed += medicationId
        }
    }

    private val record = MedicalRecordRef("s1", "MedicationStatement", "met")

    @Test
    fun `opening the page looks at the record once, and a dose logged meanwhile does not look again`() = runTest {
        val mirror = RecordingMirror(MedicationRecordState.Mirrored(record))
        val detail = MedicationDetailViewModel(repository, "met", clock = { Now }, recordMirror = mirror)

        repository.log(DoseLog("met", "2026-03-10T08:00", Today, DoseStatus.TAKEN, updatedAt = Now.toInstant()))

        assertThat(detail.uiState.value.record).isEqualTo(MedicationRecordState.Mirrored(record))
        assertThat(detail.uiState.value.recordPermissions).containsExactly("write-medical")
        assertThat(detail.uiState.value.recent.taken).isEqualTo(2)
        assertThat(mirror.synced).containsExactly("met")
    }

    @Test
    fun `archiving writes the record again, since it says whether the medication is still taken`() = runTest {
        val mirror = RecordingMirror(MedicationRecordState.Mirrored(record))
        val detail = MedicationDetailViewModel(repository, "met", clock = { Now }, recordMirror = mirror)

        detail.archive()

        assertThat(mirror.synced).containsExactly("met", "met")
    }

    @Test
    fun `deleting takes the record along only when the page showed one`() = runTest {
        val shown = RecordingMirror(MedicationRecordState.Mirrored(record))
        val notShown = RecordingMirror(MedicationRecordState.NeedsWriteAccess)

        MedicationDetailViewModel(repository, "met", clock = { Now }, recordMirror = shown).delete()
        MedicationDetailViewModel(repository, "other", clock = { Now }, recordMirror = notShown).delete()

        assertThat(shown.removed).containsExactly("met")
        assertThat(notShown.removed).isEmpty()
    }

    @Test
    fun `access asked for once is remembered, so a refusal is not asked again in vain`() = runTest {
        val preferences = object : MedicalRecordsPreferences {
            override var firstPermissionRequestDone = false
            override var betaNoticeSeen = false
        }
        val detail = MedicationDetailViewModel(
            repository,
            "met",
            clock = { Now },
            recordMirror = RecordingMirror(MedicationRecordState.NeedsWriteAccess),
            medicalPreferences = preferences,
        )

        detail.onRecordAccessRequested()

        assertThat(preferences.firstPermissionRequestDone).isTrue()
        assertThat(detail.uiState.value.recordFirstRequestDone).isTrue()
    }

    @Test
    fun `it shows the schedule in force, the next dose, and its own doses of the last thirty days`() = runTest {
        val state = detail().uiState.value

        assertThat(state.name).isEqualTo("Metformin")
        assertThat(state.schedule).isEqualTo(ScheduleSummary(ScheduleRule.Daily, listOf(at("08:00"), at("20:00"))))
        assertThat(state.nextDose?.key).isEqualTo("2026-03-10T20:00")
        // Nine days of two doses, and this morning's: one of them taken. The other medication's dose is not counted.
        assertThat(state.recent).isEqualTo(PeriodCounts(taken = 1, notLogged = 18))
        assertThat(state.archived).isFalse()
    }

    @Test
    fun `it lists its own doses of the last days, today first, and a dose is logged and put right from the page`() = runTest {
        val detail = detail()
        val days = detail.uiState.value.recentDays

        assertThat(days.map { it.date }).containsExactlyElementsIn((0L..6L).map { Today.minusDays(it) }).inOrder()
        assertThat(days.flatMap { day -> day.doses.map { it.medicationId } }.distinct()).containsExactly("met")
        detail.take(days.first().doses.first { it.time == java.time.LocalTime.of(8, 0) })
        detail.undo(days[1].doses.first())

        assertThat(repository.logs.getValue("met" to "2026-03-10T08:00").status).isEqualTo(DoseStatus.TAKEN)
        assertThat(repository.logs.getValue("met" to "2026-03-09T08:00").status).isEqualTo(DoseStatus.CLEARED)
        assertThat(detail.uiState.value.recentDays.first().doses.first().standing).isEqualTo(DoseStanding.TAKEN)
    }

    @Test
    fun `it says whether this phone reminds of it, and each time with its amount`() = runTest {
        val reminders = FakeMedicationReminderSettings(on = true)
        repository.stored["met"] = plan("met", "Metformin", ScheduleRule.Daily, at("08:00", quantity = 2.0))
        val on = MedicationDetailViewModel(repository, "met", clock = { Now }, reminders = reminders)
        reminders.muted += "met"
        val off = MedicationDetailViewModel(repository, "met", clock = { Now }, reminders = reminders)
        repository.stored["ibu"] = plan("ibu", "Ibuprofen", ScheduleRule.AsNeeded, asNeededQuantity = 2.0)
        val asNeeded = MedicationDetailViewModel(repository, "ibu", clock = { Now }, reminders = reminders)

        assertThat(on.uiState.value.remindersOn).isTrue()
        assertThat(on.uiState.value.schedule.times).containsExactly(at("08:00", quantity = 2.0))
        assertThat(off.uiState.value.remindersOn).isFalse()
        // Taken as needed, it has no reminder to speak of, and a dose is logged from its page.
        assertThat(asNeeded.uiState.value.remindersOn).isNull()
        assertThat(asNeeded.uiState.value.asNeededQuantity).isEqualTo(2.0)
        assertThat(asNeeded.uiState.value.logAnother).isNull()
        asNeeded.logAsNeeded(asNeeded.uiState.value.asNeeded!!)
        assertThat(repository.logs.values.filter { it.medicationId == "ibu" }.map { it.quantity }).containsExactly(2.0)
    }

    @Test
    fun `a dose beside the schedule is logged from its page, today or a day before, and an archived medication has none`() = runTest {
        repository.stored["met"] = plan("met", "Metformin", ScheduleRule.Daily, at("08:00", quantity = 2.0))
        val detail = detail()
        val row = detail.uiState.value.logAnother!!

        detail.logAsNeededAt(row, detail.today(), LocalTime.of(9, 30), 1.0)
        // A dose forgotten yesterday (#490).
        detail.logAsNeededAt(row, Today.minusDays(1), LocalTime.of(21, 0), 1.0)

        assertThat(row.offeredQuantity).isEqualTo(2.0)
        val log = repository.logs.values.single { it.medicationId == "met" && it.date == Today }
        assertThat(log.slot).startsWith("x-")
        assertThat(log.quantity).isEqualTo(1.0)
        // Beside yesterday's scheduled 08:00, which the fixture holds.
        val yesterday = repository.logs.values.single { it.medicationId == "met" && it.date == Today.minusDays(1) && it.slot.startsWith("x-") }
        assertThat(yesterday.takenAt).isEqualTo(Today.minusDays(1).atTime(21, 0).atZone(Zone).toInstant())
        detail.archive()
        assertThat(detail.uiState.value.logAnother).isNull()
    }

    @Test
    fun `archiving ends what is due and keeps the schedule to show, and taking it up again brings it back`() = runTest {
        val detail = detail()

        detail.archive()
        val archived = detail.uiState.value
        detail.unarchive()
        val resumed = detail.uiState.value

        assertThat(archived.archived).isTrue()
        assertThat(archived.nextDose).isNull()
        assertThat(archived.schedule.rule).isEqualTo(ScheduleRule.Daily)
        assertThat(resumed.archived).isFalse()
        assertThat(resumed.nextDose?.key).isEqualTo("2026-03-10T20:00")
        assertThat(repository.stored.getValue("met").versions).hasSize(2)
    }

    @Test
    fun `deleting removes the medication and closes the page, and a later change does not reopen it`() = runTest {
        val detail = detail()

        detail.delete()
        repository.save(repository.stored.getValue("other"))

        assertThat(detail.uiState.value.deleted).isTrue()
        assertThat(repository.deleted).containsExactly("met")
        assertThat(detail.uiState.value.error).isNull()
    }

    @Test
    fun `an id that names nothing is not found, and no id is a missing argument`() = runTest {
        assertThat(detail("gone").uiState.value.error).isEqualTo(ScreenError.NotFound)
        assertThat(detail(null).uiState.value.error).isEqualTo(ScreenError.MissingArgument)
    }

    @Test
    fun `a failed write keeps the page and says why`() = runTest {
        val detail = detail()
        repository.failure = IllegalStateException("disk")

        detail.archive()

        assertThat(detail.uiState.value.error).isNotNull()
        assertThat(repository.stored.getValue("met").medication.isArchived).isFalse()
    }

    @Test
    fun `a medication that holds nutrients shows them and asks whether nutrition may be written, and one that holds none asks nothing`() = runTest {
        repository.stored["d3"] = plan("d3", "Vitamin D3").let { it.copy(medication = it.medication.copy(nutrients = mapOf(NutritionNutrient.VITAMIN_D to 0.000025))) }
        val nutrition = mockk<NutritionRepository> {
            coEvery { hasNutritionWritePermission() } returns false
            every { nutritionWritePermissions } returns setOf("write-nutrition")
        }

        val vitaminD = MedicationDetailViewModel(repository, "d3", clock = { Now }, nutrition = nutrition).uiState.value
        MedicationDetailViewModel(repository, "met", clock = { Now }, nutrition = nutrition)

        assertThat(vitaminD.nutrients).containsExactly(NutritionNutrient.VITAMIN_D, 0.000025)
        assertThat(vitaminD.canWriteNutrition).isFalse()
        assertThat(vitaminD.nutritionPermissions).containsExactly("write-nutrition")
        coVerify(exactly = 1) { nutrition.hasNutritionWritePermission() }
    }

    @Test
    fun `the page shows what is left and until when, and a refill adds to it`() = runTest {
        repository.stored["met"] = plan("met", "Metformin")
            .let { it.copy(medication = it.medication.copy(supply = MedicationSupply(4.0, Now.minusHours(3).toInstant(), remindAt = 3.0))) }
        repository.log(DoseLog("met", "2026-03-10T08:00", Today, DoseStatus.TAKEN, Now.toInstant(), quantity = 1.0, takenAt = Now.minusHours(2).toInstant()))
        // Another medication's dose is not this one's.
        repository.log(DoseLog("other", "2026-03-10T09:00", Today, DoseStatus.TAKEN, Now.toInstant(), quantity = 1.0, takenAt = Now.minusHours(1).toInstant()))
        val detail = detail()
        val before = detail.uiState.value

        detail.refill(30.0)

        assertThat(before.supply).isEqualTo(SupplyLeft(3.0, isLow = true))
        assertThat(before.supplyLastsUntil).isEqualTo(Today.plusDays(1))
        assertThat(detail.uiState.value.supply).isEqualTo(SupplyLeft(33.0, isLow = false))
        assertThat(repository.stored.getValue("met").medication.updatedAt).isEqualTo(Now.toInstant())
        assertThat(detail("other").uiState.value.supply).isNull()
    }
}
