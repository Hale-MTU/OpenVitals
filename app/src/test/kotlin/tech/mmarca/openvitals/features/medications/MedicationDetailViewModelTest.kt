package tech.mmarca.openvitals.features.medications

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.features.medications.MedicationTestData.Now
import tech.mmarca.openvitals.features.medications.MedicationTestData.Today
import tech.mmarca.openvitals.features.medications.MedicationTestData.at
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan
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
}
