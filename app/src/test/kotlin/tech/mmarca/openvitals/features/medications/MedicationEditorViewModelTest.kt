package tech.mmarca.openvitals.features.medications

import com.google.common.truth.Truth.assertThat
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationProblem
import tech.mmarca.openvitals.domain.medication.MedicationStrength
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.archived
import tech.mmarca.openvitals.features.medications.MedicationTestData.Now
import tech.mmarca.openvitals.features.medications.MedicationTestData.Today
import tech.mmarca.openvitals.features.medications.MedicationTestData.at
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan
import tech.mmarca.openvitals.util.MainDispatcherRule

/** What the editor saves: a new medication due from the next minute, and an edit that leaves the past alone. */
class MedicationEditorViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeMedicationRepository()

    private fun editor(editId: String? = null) = MedicationEditorViewModel(repository, editId, clock = { Now }, newId = { "new-id" })

    @Test
    fun `a new medication is saved with what was typed, due from the minute after`() = runTest {
        val editor = editor()
        editor.update {
            it.copy(
                name = "  Metformin ",
                nickname = "Morning pill",
                form = MedicationForm.CAPSULE,
                strength = "0,5",
                strengthUnit = " g ",
                note = "With food",
                times = listOf(EditorDoseTime(LocalTime.of(20, 0), "2"), EditorDoseTime(LocalTime.of(8, 0), "1")),
            )
        }

        editor.save()

        val plan = repository.stored.getValue("new-id")
        assertThat(editor.uiState.value.saved).isTrue()
        assertThat(plan.medication.name).isEqualTo("Metformin")
        assertThat(plan.medication.nickname).isEqualTo("Morning pill")
        assertThat(plan.medication.form).isEqualTo(MedicationForm.CAPSULE)
        assertThat(plan.medication.strength).isEqualTo(MedicationStrength(0.5, "g"))
        assertThat(plan.medication.startDate).isEqualTo(Today)
        assertThat(plan.medication.createdAt).isEqualTo(Now.toInstant())
        assertThat(plan.versions.single().effectiveFrom).isEqualTo(LocalDateTime.of(2026, 3, 10, 10, 16))
        assertThat(plan.versions.single().times).containsExactly(at("08:00"), at("20:00", 2.0)).inOrder()
    }

    @Test
    fun `a save is refused for each thing wrong, and typing again clears what was said`() = runTest {
        val editor = editor()
        editor.update {
            it.copy(
                kind = ScheduleKind.WEEKDAYS,
                endDate = Today.minusDays(1),
                strength = "strong",
                times = listOf(EditorDoseTime(LocalTime.of(8, 0), "one"), EditorDoseTime(LocalTime.of(8, 0, 30), "1")),
            )
        }

        editor.save()

        assertThat(editor.uiState.value.problems).containsExactly(
            MedicationProblem.NAME_MISSING,
            MedicationProblem.END_BEFORE_START,
            MedicationProblem.NO_DAYS,
            MedicationProblem.DUPLICATE_TIME,
            MedicationProblem.QUANTITY_NOT_POSITIVE,
        )
        assertThat(repository.stored).isEmpty()
        editor.update { it.copy(name = "Metformin") }
        assertThat(editor.uiState.value.problems).isEmpty()
    }

    @Test
    fun `each kind of schedule is saved as its rule, with its numbers read as typed`() = runTest {
        fun saved(change: (MedicationEditorUiState) -> MedicationEditorUiState) = editor().let { editor ->
            editor.update { change(it.copy(name = "X")) }
            editor.save()
            repository.stored.getValue("new-id").versions.single()
        }

        assertThat(saved { it.copy(kind = ScheduleKind.WEEKDAYS, days = setOf(DayOfWeek.MONDAY)) }.rule).isEqualTo(ScheduleRule.Weekdays(setOf(DayOfWeek.MONDAY)))
        assertThat(saved { it.copy(kind = ScheduleKind.EVERY_N_DAYS, interval = " 3 ") }.rule).isEqualTo(ScheduleRule.EveryNDays(3, Today))
        assertThat(saved { it.copy(kind = ScheduleKind.CYCLIC, daysOn = "21", daysOff = "7", anchor = Today.minusDays(3)) }.rule)
            .isEqualTo(ScheduleRule.Cyclic(21, 7, Today.minusDays(3)))
        val asNeeded = saved { it.copy(kind = ScheduleKind.AS_NEEDED, asNeededQuantity = "2") }
        assertThat(asNeeded.rule).isEqualTo(ScheduleRule.AsNeeded)
        assertThat(asNeeded.times).isEmpty()
        assertThat(asNeeded.asNeededQuantity).isEqualTo(2.0)
    }

    @Test
    fun `an edit opens with what is stored, and a change to the name alone starts no new schedule`() = runTest {
        repository.stored["met"] = plan("met", "Metformin", ScheduleRule.Cyclic(21, 7, Today.minusDays(9)), at("08:00", 1.5))
        val editor = editor("met")
        val opened = editor.uiState.value

        editor.update { it.copy(name = "Metformin XR") }
        editor.save()

        assertThat(opened.isEdit).isTrue()
        assertThat(listOf(opened.kind.name, opened.daysOn, opened.daysOff, opened.times.single().quantity)).containsExactly("CYCLIC", "21", "7", "1.5").inOrder()
        assertThat(opened.anchor).isEqualTo(Today.minusDays(9))
        val saved = repository.stored.getValue("met")
        assertThat(saved.medication.name).isEqualTo("Metformin XR")
        assertThat(saved.medication.createdAt).isEqualTo(MedicationTestData.Created)
        assertThat(saved.medication.updatedAt).isEqualTo(Now.toInstant())
        assertThat(saved.versions).isEqualTo(repository.stored.getValue("met").versions)
        assertThat(saved.versions).hasSize(1)
    }

    @Test
    fun `an edit of the times ends the schedule in force at the next minute and opens a new one`() = runTest {
        repository.stored["met"] = plan("met", "Metformin")
        val editor = editor("met")

        editor.update { it.copy(times = listOf(EditorDoseTime(LocalTime.of(9, 0), "1"))) }
        editor.save()

        val versions = repository.stored.getValue("met").versions
        assertThat(versions.map { it.effectiveTo }).containsExactly(LocalDateTime.of(2026, 3, 10, 10, 16), null).inOrder()
        assertThat(versions.last().effectiveFrom).isEqualTo(LocalDateTime.of(2026, 3, 10, 10, 16))
        assertThat(versions.first().times).containsExactly(at("08:00"), at("20:00")).inOrder()
        assertThat(versions.last().times).containsExactly(at("09:00"))
    }

    @Test
    fun `an archived medication shows the schedule it last had and saves without one in force`() = runTest {
        repository.stored["met"] = plan("met", "Metformin").archived(Now.toLocalDateTime().minusDays(2), Now.toInstant())
        val editor = editor("met")

        editor.update { it.copy(note = "Stopped by the doctor", times = emptyList()) }
        editor.save()

        assertThat(editor.uiState.value.scheduleLocked).isTrue()
        assertThat(editor.uiState.value.saved).isTrue()
        val saved = repository.stored.getValue("met")
        assertThat(saved.medication.note).isEqualTo("Stopped by the doctor")
        assertThat(saved.current).isNull()
        assertThat(saved.versions).hasSize(1)
    }

    @Test
    fun `adding a time offers the hour after the last, and the last one cannot be taken for another`() = runTest {
        val editor = editor()

        editor.addTime()
        editor.addTime()
        editor.removeTime(1)

        assertThat(editor.uiState.value.times.map { it.time }).containsExactly(LocalTime.of(8, 0), LocalTime.of(10, 0)).inOrder()
    }

    @Test
    fun `an id that names nothing is not found, and a failed save keeps the form and says why`() = runTest {
        assertThat(editor("gone").uiState.value.error).isEqualTo(ScreenError.NotFound)

        val editor = editor()
        editor.update { it.copy(name = "Metformin") }
        repository.failure = IllegalStateException("disk")
        editor.save()

        assertThat(editor.uiState.value.saved).isFalse()
        assertThat(editor.uiState.value.isSaving).isFalse()
        assertThat(editor.uiState.value.error).isNotNull()
        assertThat(editor.uiState.value.name).isEqualTo("Metformin")
    }
}
