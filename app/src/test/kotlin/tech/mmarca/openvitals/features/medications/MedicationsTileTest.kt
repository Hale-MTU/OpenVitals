package tech.mmarca.openvitals.features.medications

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.LocalTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.archived
import tech.mmarca.openvitals.features.medications.MedicationTestData.Created
import tech.mmarca.openvitals.features.medications.MedicationTestData.Now
import tech.mmarca.openvitals.features.medications.MedicationTestData.Today
import tech.mmarca.openvitals.features.medications.MedicationTestData.at
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan

/** The dashboard tile: today's doses and the next one, at a quarter past ten on a Tuesday morning. */
class MedicationsTileTest {
    private val now = Now.toLocalDateTime()
    private val metformin = plan("met", "Metformin")

    private fun log(slot: String, status: DoseStatus) = DoseLog("met", slot, Today, status, Created)

    @Test
    fun `the morning dose nobody logged is counted, and the evening one is next`() {
        val tile = medicationsTile(listOf(metformin), emptyList(), now)

        assertThat(tile?.copy(doses = emptyList())).isEqualTo(MedicationsTileDisplay(PeriodCounts(notLogged = 1), Today.atTime(20, 0)))
        assertThat(tile!!.hasUnlogged).isTrue()
        // Today's doses in order, for a tile with room to list them.
        assertThat(tile.doses).containsExactly(
            MedicationsTileDose(LocalTime.of(8, 0), "Metformin", DoseStanding.NOT_LOGGED),
            MedicationsTileDose(LocalTime.of(20, 0), "Metformin", DoseStanding.UPCOMING),
        ).inOrder()
    }

    @Test
    fun `a dose of tonight taken early is no longer the next one`() {
        val logs = listOf(log("2026-03-10T08:00", DoseStatus.TAKEN), log("2026-03-10T20:00", DoseStatus.TAKEN))

        val tile = medicationsTile(listOf(metformin), logs, now)

        assertThat(tile?.copy(doses = emptyList()))
            .isEqualTo(MedicationsTileDisplay(PeriodCounts(taken = 2), Today.plusDays(1).atTime(8, 0), nextDoseTomorrow = true))
        assertThat(tile!!.doses.map { it.standing }).containsExactly(DoseStanding.TAKEN, DoseStanding.TAKEN)
    }

    @Test
    fun `a dose further off than tomorrow is still found, and said to be far`() {
        val weekly = plan("wk", "Weekly", ScheduleRule.EveryNDays(7, Today.minusDays(1)), at("09:00"))

        val tile = medicationsTile(listOf(weekly), emptyList(), now)

        assertThat(tile?.copy(doses = emptyList())).isEqualTo(MedicationsTileDisplay(PeriodCounts(), Today.plusDays(6).atTime(9, 0), nextDoseSoon = false))
    }

    @Test
    fun `a medication taken as needed has a tile with no next dose`() {
        val tile = medicationsTile(listOf(plan("ibu", "Ibuprofen", ScheduleRule.AsNeeded, asNeededQuantity = 1.0)), emptyList(), now)

        assertThat(tile).isEqualTo(MedicationsTileDisplay(PeriodCounts(), nextDose = null, nextDoseSoon = false))
    }

    @Test
    fun `no medication in use means no tile`() {
        val archived = metformin.archived(now.minusDays(1), Instant.parse("2026-03-09T09:00:00Z"))
        val deleted = metformin.copy(medication = metformin.medication.copy(deletedAt = Created))

        assertThat(medicationsTile(emptyList(), emptyList(), now)).isNull()
        assertThat(medicationsTile(listOf(archived, deleted), emptyList(), now)).isNull()
    }

    @Test
    fun `the repository is read for today and tomorrow`() = runTest {
        val repository = FakeMedicationRepository().apply {
            stored["met"] = metformin
            logs["met" to "2026-03-10T08:00"] = log("2026-03-10T08:00", DoseStatus.SKIPPED)
        }

        assertThat(repository.dashboardTile(now)?.copy(doses = emptyList())).isEqualTo(MedicationsTileDisplay(PeriodCounts(skipped = 1), Today.atTime(20, 0)))
    }
}
