package tech.mmarca.openvitals.domain.report

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.ZoneId
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.Created
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.at
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.day
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.medication
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.moment
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.plan
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.ScheduleRule

/** The report's medications: which are in it for a range, which count as ended, and the doses of the range. */
class MedicationReportTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val now = moment("2026-03-10T10:15")

    private fun named(id: String, name: String, start: String = "2026-03-01", end: String? = null, archived: String? = null): MedicationPlan =
        plan(ScheduleRule.Daily, at("08:00"), medication = medication(id, day(start), end?.let(::day)).copy(name = name, archivedAt = archived?.let(Instant::parse)))

    private fun section(vararg plans: MedicationPlan, logs: List<DoseLog> = emptyList(), from: String = "2026-03-08", to: String = "2026-03-10") =
        medicationReportSection(plans.toList(), logs, day(from), day(to), now, madrid)

    @Test
    fun `a medication is in the report when it was taken at some time in the range, by name`() {
        val section = section(
            named("z", "Zolpidem"),
            named("a", "atorvastatin"),
            named("later", "Begins after", start = "2026-03-11"),
            named("before", "Ended before", end = "2026-03-07"),
            named("gone", "Deleted").let { it.copy(medication = it.medication.copy(deletedAt = Created)) },
        )

        assertThat(section.inUse.map { it.plan.medication.name }).containsExactly("atorvastatin", "Zolpidem").inOrder()
        assertThat(section.ended).isEmpty()
        assertThat(section.isEmpty).isFalse()
        assertThat(section().isEmpty).isTrue()
    }

    @Test
    fun `one archived, or past its last day, is listed as ended with that day, and one with a last day ahead is still in use`() {
        val section = section(
            named("arch", "Archived", archived = "2026-03-09T09:00:00Z"),
            named("done", "Finished", end = "2026-03-09"),
            named("soon", "Ends soon", end = "2026-03-20"),
            named("both", "Stopped early", end = "2026-03-20", archived = "2026-03-08T23:30:00Z"),
        )

        assertThat(section.inUse.map { it.plan.medication.name to it.lastDay }).containsExactly("Ends soon" to null)
        // An archive at half past eleven at night in UTC is already the next day in Madrid.
        assertThat(section.ended.map { it.plan.medication.name to it.lastDay })
            .containsExactly("Archived" to day("2026-03-09"), "Finished" to day("2026-03-09"), "Stopped early" to day("2026-03-09")).inOrder()
    }

    @Test
    fun `the counts are a medication's own doses in the range that have come due`() {
        val metformin = plan(medication = medication("met"))
        val other = named("other", "Other")
        val logs = listOf(
            DoseLog("met", "2026-03-08T08:00", day("2026-03-08"), DoseStatus.TAKEN, Created),
            DoseLog("met", "2026-03-08T20:00", day("2026-03-08"), DoseStatus.SKIPPED, Created),
            DoseLog("met", "2026-03-07T08:00", day("2026-03-07"), DoseStatus.TAKEN, Created),
            DoseLog("other", "2026-03-10T08:00", day("2026-03-10"), DoseStatus.TAKEN, Created),
        )

        val section = section(metformin, other, logs = logs)

        // The 8th: one taken, one skipped. The 9th: two not logged. The 10th: the morning not logged, the evening still ahead.
        assertThat(section.inUse.single { it.plan.medication.id == "met" }.counts).isEqualTo(PeriodCounts(taken = 1, skipped = 1, notLogged = 3))
        assertThat(section.inUse.single { it.plan.medication.id == "other" }.counts).isEqualTo(PeriodCounts(taken = 1, notLogged = 2))
    }
}
