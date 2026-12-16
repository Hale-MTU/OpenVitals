package tech.mmarca.openvitals.data.repository

import com.google.common.truth.Truth.assertThat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.local.medication.FakeMedicationDao
import tech.mmarca.openvitals.data.local.medication.MedicationReminderSlotEntity
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.DoseTime
import tech.mmarca.openvitals.domain.medication.Medication
import tech.mmarca.openvitals.domain.medication.MedicationCoding
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationOrigin
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.MedicationStrength
import tech.mmarca.openvitals.domain.medication.MedicationSupply
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.ScheduleVersion
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.medication.withSchedule
import tech.mmarca.openvitals.util.MainDispatcherRule

/** What is saved reads back the same, a deletion leaves only a mark, and a dose is never logged twice. */
class MedicationRepositoryImplTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val dao = FakeMedicationDao()
    private val repository = MedicationRepositoryImpl(dao, mainDispatcherRule.dispatcherProvider)

    private val created = Instant.parse("2026-03-01T09:00:00Z")
    private val start = LocalDate.of(2026, 3, 1)

    private fun medication(id: String = "med-1") = Medication(
        id = id,
        name = "Metformin",
        startDate = start,
        createdAt = created,
        updatedAt = created,
        nickname = "Morning pill",
        form = MedicationForm.CAPSULE,
        strength = MedicationStrength(500.0, "mg"),
        activeIngredient = "Metformin hydrochloride",
        codings = listOf(MedicationCoding("http://www.whocc.no/atc", "A10BA02", "metformin"), MedicationCoding(null, "655292")),
        note = "With food",
        color = "teal",
        endDate = LocalDate.of(2026, 12, 24),
        origin = MedicationOrigin("https://clinic.example/fhir", "MedicationStatement", "m1"),
        nutrients = mapOf(NutritionNutrient.VITAMIN_D to 0.000025, NutritionNutrient.CALCIUM to 0.5),
        supply = MedicationSupply(28.0, created, remindAt = 7.0),
    )

    private fun version(rule: ScheduleRule, vararg times: DoseTime, from: String = "2026-03-01T00:00", to: String? = null, asNeeded: Double? = null) =
        ScheduleVersion(LocalDateTime.parse(from), rule, times.toList(), to?.let(LocalDateTime::parse), asNeeded)

    private fun at(time: String, quantity: Double = 1.0) = DoseTime(LocalTime.parse(time), quantity)

    private fun log(slot: String, status: DoseStatus = DoseStatus.TAKEN, medicationId: String = "med-1", date: String = "2026-03-10", updated: Instant = created) =
        DoseLog(medicationId, slot, LocalDate.parse(date), status, updatedAt = updated, quantity = 1.5, takenAt = created, zoneOffsetSeconds = 3600)

    @Test
    fun `a medication reads back with every field and every kind of schedule`() = runTest {
        val plan = MedicationPlan(
            medication(),
            listOf(
                version(ScheduleRule.Daily, at("08:00", 2.0), at("20:00"), to = "2026-03-05T10:01"),
                version(ScheduleRule.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY)), at("09:00"), from = "2026-03-05T10:01", to = "2026-03-06T00:00"),
                version(ScheduleRule.EveryNDays(3, start), at("09:00"), from = "2026-03-06T00:00", to = "2026-03-07T00:00"),
                version(ScheduleRule.Cyclic(21, 7, start), at("21:30"), from = "2026-03-07T00:00", to = "2026-03-08T00:00"),
                version(ScheduleRule.AsNeeded, from = "2026-03-08T00:00", asNeeded = 2.0),
            ),
        )

        repository.save(plan)

        assertThat(repository.plan("med-1")).isEqualTo(plan)
        assertThat(repository.plans()).containsExactly(plan)
        assertThat(dao.scheduleRows.map { it.effectiveFrom }).contains("2026-03-05T10:01")
        assertThat(dao.timeRows.map { it.time }).containsExactly("08:00", "20:00", "09:00", "09:00", "21:30")
    }

    @Test
    fun `saving an edit replaces the versions and leaves no time of an old one behind`() = runTest {
        val first = MedicationPlan(medication(), listOf(version(ScheduleRule.Daily, at("08:00"), at("14:00"), at("20:00"))))
        repository.save(first)
        val edited = first.withSchedule(ScheduleRule.Daily, listOf(at("09:00")), LocalDateTime.parse("2026-03-10T12:00"), created.plusSeconds(60))

        repository.save(edited)

        assertThat(repository.plan("med-1")).isEqualTo(edited)
        assertThat(dao.scheduleRows).hasSize(2)
        assertThat(dao.timeRows).hasSize(4)
    }

    @Test
    fun `one medication's save does not touch another's schedule`() = runTest {
        val one = MedicationPlan(medication("med-1"), listOf(version(ScheduleRule.Daily, at("08:00"))))
        val two = MedicationPlan(medication("med-2"), listOf(version(ScheduleRule.Daily, at("21:00"))))
        repository.save(one)
        repository.save(two)

        repository.save(one.copy(versions = emptyList()))

        assertThat(repository.plan("med-1")?.versions).isEmpty()
        assertThat(repository.plan("med-2")).isEqualTo(two)
    }

    @Test
    fun `a deleted medication leaves a mark that says nothing of what it was`() = runTest {
        repository.save(MedicationPlan(medication(), listOf(version(ScheduleRule.Daily, at("08:00")))))
        repository.log(log("2026-03-10T08:00"))
        dao.reminderRows += MedicationReminderSlotEntity("med-1", "2026-03-10T08:00", 1L, null, null, null)
        val deletedAt = created.plusSeconds(3600)

        repository.delete("med-1", deletedAt)
        repository.delete("never-saved", deletedAt)

        val mark = dao.medicationRows.getValue("med-1")
        assertThat(repository.plans()).isEmpty()
        assertThat(repository.plan("med-1")).isNull()
        assertThat(mark.deletedAtMillis).isEqualTo(deletedAt.toEpochMilli())
        assertThat(mark.updatedAtMillis).isEqualTo(deletedAt.toEpochMilli())
        assertThat(listOf(mark.name, mark.note, mark.codings, mark.nutrients)).containsExactly("", "", "[]", "{}").inOrder()
        assertThat(listOfNotNull(mark.nickname, mark.activeIngredient, mark.strengthUnit, mark.originResourceId, mark.color, mark.endDate, mark.supplyCount, mark.supplyCountedAtMillis)).isEmpty()
        assertThat(dao.scheduleRows + dao.timeRows + dao.doseRows.values + dao.reminderRows).isEmpty()
        assertThat(dao.medicationRows.keys).containsExactly("med-1")
    }

    @Test
    fun `doses read back for the days asked, both ends included`() = runTest {
        repository.log(log("2026-03-09T20:00", date = "2026-03-09"))
        repository.log(log("2026-03-10T08:00"))
        repository.log(log("x-as-needed", DoseStatus.SKIPPED, date = "2026-03-11"))
        repository.log(log("2026-03-12T08:00", date = "2026-03-12"))

        val doses = repository.doses(LocalDate.of(2026, 3, 10), LocalDate.of(2026, 3, 11))

        assertThat(doses).containsExactly(log("2026-03-10T08:00"), log("x-as-needed", DoseStatus.SKIPPED, date = "2026-03-11"))
    }

    @Test
    fun `the doses taken since a moment are those taken after it, whatever day they count on`() = runTest {
        val before = log("2026-03-10T08:00")
        val after = log("2026-03-09T20:00", date = "2026-03-09").copy(takenAt = created.plusSeconds(60))
        repository.log(before)
        repository.log(after)
        repository.log(log("2026-03-10T20:00", DoseStatus.SKIPPED).copy(takenAt = null))

        assertThat(repository.dosesTakenSince(created)).containsExactly(after)
    }

    @Test
    fun `logging the same dose twice leaves one row, the later word`() = runTest {
        repository.log(log("2026-03-10T08:00"))
        repository.log(log("2026-03-10T08:00", DoseStatus.SKIPPED, updated = created.plusSeconds(5)))

        assertThat(dao.doseRows).hasSize(1)
        assertThat(repository.doses(start, start.plusDays(30)).single().status).isEqualTo(DoseStatus.SKIPPED)
    }

    @Test
    fun `a tap on a reminder writes only where nothing stands for the dose`() = runTest {
        val slot = "2026-03-10T08:00"

        val first = repository.logIfUnlogged(log(slot))
        val second = repository.logIfUnlogged(log(slot, DoseStatus.SKIPPED))
        repository.log(log(slot, DoseStatus.CLEARED))
        val afterUndo = repository.logIfUnlogged(log(slot, DoseStatus.SKIPPED))

        assertThat(listOf(first, second, afterUndo)).containsExactly(true, false, true).inOrder()
        assertThat(dao.doseRows.values.single().status).isEqualTo("SKIPPED")
    }

    @Test
    fun `a change is announced after a write, not for what was already there`() = runTest(UnconfinedTestDispatcher()) {
        repository.save(MedicationPlan(medication(), emptyList()))
        var announced = 0
        val watching = launch { repository.changes().collect { announced += 1 } }

        assertThat(announced).isEqualTo(0)
        repository.log(log("2026-03-10T08:00"))

        assertThat(announced).isAtLeast(1)
        watching.cancel()
    }

    @Test
    fun `a row a newer version wrote in words this one does not know is read with care, not guessed`() = runTest {
        repository.save(MedicationPlan(medication(), listOf(version(ScheduleRule.Daily, at("08:00")))))
        dao.medicationRows["med-1"] = dao.medicationRows.getValue("med-1")
            .copy(form = "NASAL_SWAB", codings = "not json", nutrients = """{"VITAMIN_D":2.5E-5,"STARDUST":1.0,"IRON":-1.0}""")
        dao.scheduleRows[0] = dao.scheduleRows[0].copy(kind = "LUNAR")
        repository.log(log("2026-03-10T08:00"))
        dao.doseRows.replaceAll { _, row -> row.copy(status = "POSTPONED") }

        val plan = repository.plan("med-1")!!

        assertThat(plan.medication.form).isEqualTo(MedicationForm.OTHER)
        assertThat(plan.medication.codings).isEmpty()
        assertThat(plan.medication.nutrients).containsExactly(NutritionNutrient.VITAMIN_D, 0.000025)
        assertThat(plan.versions).isEmpty()
        assertThat(repository.doses(start, start.plusDays(30))).isEmpty()
    }
}
