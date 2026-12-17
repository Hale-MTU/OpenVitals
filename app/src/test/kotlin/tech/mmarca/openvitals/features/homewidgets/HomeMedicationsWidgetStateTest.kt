package tech.mmarca.openvitals.features.homewidgets

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.google.common.truth.Truth.assertThat
import java.time.LocalTime
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.Medication
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.archived
import tech.mmarca.openvitals.domain.medication.firstSchedule
import tech.mmarca.openvitals.features.medications.MedicationTestData.Created
import tech.mmarca.openvitals.features.medications.MedicationTestData.Now
import tech.mmarca.openvitals.features.medications.MedicationTestData.Today
import tech.mmarca.openvitals.features.medications.MedicationTestData.at
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan

/** The medications widget: what it stores of today, and what it shows of that as the clock moves. */
class HomeMedicationsWidgetStateTest {
    private val now = Now.toLocalDateTime()
    private val plans = listOf(
        plan("met", "Metformin"),
        plan("ator", "Atorvastatin", ScheduleRule.Daily, at("20:00")),
        plan("ibu", "Ibuprofen", ScheduleRule.AsNeeded, asNeededQuantity = 1.0),
    )

    private fun log(id: String, slot: String, status: DoseStatus) = DoseLog(id, slot, Today, status, Created)

    private fun snapshot(vararg logs: DoseLog) = HomeMedicationsSnapshot.from(plans, logs.toList(), now)

    @Test
    fun `the snapshot counts today's doses by time of day, and names no medication`() {
        val snapshot = snapshot(log("met", "2026-03-10T08:00", DoseStatus.TAKEN), log("ibu", "x-1", DoseStatus.TAKEN))

        assertThat(snapshot).isEqualTo(
            HomeMedicationsSnapshot(
                date = Today,
                inUse = true,
                groups = listOf(HomeMedicationGroup(LocalTime.of(8, 0), open = 0, taken = 1, skipped = 0), HomeMedicationGroup(LocalTime.of(20, 0), open = 2, taken = 0, skipped = 0)),
                takenBeside = 1,
            ),
        )
        val stored = mutablePreferencesOf().apply { putMedicationsSnapshot(snapshot) }
        assertThat(stored.toMedicationsSnapshot()).isEqualTo(snapshot)
        assertThat(stored.asMap().values.joinToString()).doesNotContain("Metformin")
    }

    @Test
    fun `a dose due before its medication was added shows only once it is logged`() {
        val added = MedicationPlan(
            Medication(id = "d3", name = "Vitamin D3", startDate = Today, createdAt = Now.toInstant(), updatedAt = Now.toInstant()),
            listOf(firstSchedule(Today, ScheduleRule.Daily, listOf(at("08:00")), now = now.minusMinutes(30))),
        )

        val alone = HomeMedicationsSnapshot.from(listOf(added), emptyList(), now)
        val taken = HomeMedicationsSnapshot.from(listOf(added), listOf(log("d3", "2026-03-10T08:00", DoseStatus.TAKEN)), now)

        assertThat(alone.groups).isEmpty()
        assertThat(HomeMedicationsView.of(alone, now)!!.notLogged).isEqualTo(0)
        assertThat(taken.groups).containsExactly(HomeMedicationGroup(LocalTime.of(8, 0), open = 0, taken = 1, skipped = 0))
    }

    @Test
    fun `a dose not logged leads, then the next dose, then what was taken`() {
        val late = HomeMedicationsView.of(snapshot(), now)!!
        val ahead = HomeMedicationsView.of(snapshot(log("met", "2026-03-10T08:00", DoseStatus.SKIPPED)), now)!!
        val done = HomeMedicationsView.of(
            snapshot(
                log("met", "2026-03-10T08:00", DoseStatus.TAKEN),
                log("met", "2026-03-10T20:00", DoseStatus.TAKEN),
                log("ator", "2026-03-10T20:00", DoseStatus.SKIPPED),
            ),
            now,
        )!!

        assertThat(listOf(late.notLogged, late.nextDose, late.taken)).containsExactly(1, LocalTime.of(20, 0), 0).inOrder()
        assertThat(late.lines).containsExactly(
            LocalTime.of(8, 0) to HomeMedicationStanding.NOT_LOGGED,
            LocalTime.of(20, 0) to HomeMedicationStanding.UPCOMING,
        ).inOrder()
        assertThat(ahead.notLogged).isEqualTo(0)
        assertThat(ahead.lines.first().second).isEqualTo(HomeMedicationStanding.SKIPPED)
        assertThat(listOf(done.notLogged, done.nextDose, done.taken)).containsExactly(0, null, 2).inOrder()
        // One taken and one skipped at eight in the evening: the time reads as taken.
        assertThat(done.lines.last().second).isEqualTo(HomeMedicationStanding.TAKEN)
    }

    @Test
    fun `the same snapshot reads differently as the clock moves, and not at all on another day`() {
        val snapshot = snapshot()

        val evening = HomeMedicationsView.of(snapshot, Today.atTime(20, 30))!!

        assertThat(evening.notLogged).isEqualTo(3)
        assertThat(evening.nextDose).isNull()
        assertThat(evening.lines.map { it.second }).containsExactly(HomeMedicationStanding.NOT_LOGGED, HomeMedicationStanding.NOT_LOGGED)
        assertThat(HomeMedicationsView.of(snapshot, Today.plusDays(1).atTime(0, 5))).isNull()
    }

    @Test
    fun `no medication in use shows nothing of doses, and a widget never refreshed reads as empty`() {
        val archived = plans.first().archived(now.minusDays(1), Created)
        val none = HomeMedicationsSnapshot.from(listOf(archived), emptyList(), now)

        assertThat(none).isEqualTo(HomeMedicationsSnapshot(Today, inUse = false))
        assertThat(HomeMedicationsView.of(none, now)).isNull()
        assertThat(mutablePreferencesOf().toMedicationsSnapshot()).isEqualTo(HomeMedicationsSnapshot(date = null))
    }
}
