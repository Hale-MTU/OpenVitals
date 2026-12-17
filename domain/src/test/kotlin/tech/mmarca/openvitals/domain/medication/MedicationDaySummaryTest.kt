package tech.mmarca.openvitals.domain.medication

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.at
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.day
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.medication
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.moment
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.plan

/** What a day shows: each dose that was due with what was said of it, and each dose logged beside the schedule. */
class MedicationDaySummaryTest {

    private val logged = Instant.parse("2026-03-10T07:05:00Z")
    private val today = day("2026-03-10")

    private fun log(slot: String, status: DoseStatus = DoseStatus.TAKEN, date: LocalDate = today, quantity: Double? = null, medicationId: String = "med-1") =
        DoseLog(medicationId, slot, date, status, updatedAt = logged, quantity = quantity, takenAt = logged, zoneOffsetSeconds = 3600)

    private fun standings(plans: List<MedicationPlan>, logs: List<DoseLog>, now: String, on: LocalDate = today) =
        dayDoses(plans, logs, on, on, moment(now))[on].orEmpty().map { it.slotKey to it.standing }

    @Test
    fun `a dose is upcoming until it comes due, then not logged until something is said of it`() {
        val plans = listOf(plan())

        assertThat(standings(plans, emptyList(), now = "2026-03-10T07:59"))
            .containsExactly("2026-03-10T08:00" to DoseStanding.UPCOMING, "2026-03-10T20:00" to DoseStanding.UPCOMING).inOrder()
        assertThat(standings(plans, emptyList(), now = "2026-03-10T08:00"))
            .containsExactly("2026-03-10T08:00" to DoseStanding.NOT_LOGGED, "2026-03-10T20:00" to DoseStanding.UPCOMING).inOrder()
        assertThat(standings(plans, listOf(log("2026-03-10T08:00"), log("2026-03-10T20:00", DoseStatus.SKIPPED)), now = "2026-03-10T08:00"))
            .containsExactly("2026-03-10T08:00" to DoseStanding.TAKEN, "2026-03-10T20:00" to DoseStanding.SKIPPED).inOrder()
    }

    @Test
    fun `on the day a medication was added, a dose due before it can be logged, and left alone is neither missed nor counted`() {
        // Added at 10:15 on the 10th: the schedule stands from 10:16, and 08:00 came before it.
        val added = MedicationPlan(medication(start = today), listOf(firstSchedule(today, ScheduleRule.Daily, listOf(at("08:00"), at("20:00")), now = moment("2026-03-10T10:15"))))
        val evening = moment("2026-03-10T21:00")

        assertThat(standings(listOf(added), emptyList(), now = "2026-03-10T21:00"))
            .containsExactly("2026-03-10T08:00" to DoseStanding.EARLY, "2026-03-10T20:00" to DoseStanding.NOT_LOGGED).inOrder()
        assertThat(doseCounts(listOf(added), emptyList(), today, today, evening)[today]).isEqualTo(PeriodCounts(notLogged = 1))
        // Logged, it is a dose of its time like any other, and counts.
        val taken = listOf(log("2026-03-10T08:00"))
        assertThat(dayDoses(listOf(added), taken, today, today, evening).getValue(today).first().let { it.standing to it.scheduled })
            .isEqualTo(DoseStanding.TAKEN to true)
        assertThat(doseCounts(listOf(added), taken, today, today, evening)[today]).isEqualTo(PeriodCounts(taken = 1, notLogged = 1))
        // The next day it is a medication like any other.
        assertThat(standings(listOf(added), emptyList(), now = "2026-03-11T09:00", on = day("2026-03-11")).first().second)
            .isEqualTo(DoseStanding.NOT_LOGGED)
    }

    @Test
    fun `a log taken back stands as if nothing was said`() {
        val cleared = listOf(log("2026-03-10T08:00", DoseStatus.CLEARED))

        assertThat(standings(listOf(plan()), cleared, now = "2026-03-10T12:00").first()).isEqualTo("2026-03-10T08:00" to DoseStanding.NOT_LOGGED)
        assertThat(doseCounts(listOf(plan()), cleared, today, today, moment("2026-03-10T12:00"))[today]).isEqualTo(PeriodCounts(notLogged = 1))
    }

    @Test
    fun `a taken dose shows the amount logged, else the amount the schedule asks for`() {
        val plans = listOf(plan(ScheduleRule.Daily, at("08:00", quantity = 2.0), at("20:00", quantity = 2.0)))

        val doses = dayDoses(plans, listOf(log("2026-03-10T08:00", quantity = 1.0)), today, today, moment("2026-03-10T21:00")).getValue(today)

        assertThat(doses.map { it.quantity }).containsExactly(1.0, 2.0).inOrder()
        assertThat(doses.map { it.scheduled }).containsExactly(true, true)
    }

    @Test
    fun `a dose logged late from a notification after midnight stays on the day it was due`() {
        val late = log("2026-03-10T23:30").copy(takenAt = Instant.parse("2026-03-10T23:10:00Z"))
        val plans = listOf(plan(ScheduleRule.Daily, at("23:30")))

        val days = dayDoses(plans, listOf(late), today, day("2026-03-11"), moment("2026-03-11T00:10"))

        assertThat(days.getValue(today).single().standing).isEqualTo(DoseStanding.TAKEN)
        assertThat(days.getValue(day("2026-03-11")).single().standing).isEqualTo(DoseStanding.UPCOMING)
    }

    @Test
    fun `a dose taken as needed is on the day it counts on, at the time on the clock it was taken`() {
        val asNeeded = plan(ScheduleRule.AsNeeded, medication = medication("med-2"))
        val first = log(DoseSlot.unscheduledKey("a"), medicationId = "med-2", quantity = 1.0)
        val second = log(DoseSlot.unscheduledKey("b"), medicationId = "med-2", quantity = 2.0)

        val doses = dayDoses(listOf(plan(), asNeeded), listOf(first, second), today, today, moment("2026-03-10T07:00")).getValue(today)

        // 07:05 UTC at +01:00 is 08:05 on the clock, between the two scheduled doses.
        assertThat(doses.map { it.time }).containsExactly(LocalTime.of(8, 0), LocalTime.of(8, 5), LocalTime.of(8, 5), LocalTime.of(20, 0)).inOrder()
        assertThat(doses.filter { !it.scheduled }.map { it.slotKey to it.standing })
            .containsExactly("x-a" to DoseStanding.TAKEN, "x-b" to DoseStanding.TAKEN).inOrder()
        assertThat(doseCounts(listOf(asNeeded), listOf(first, second), today, today, moment("2026-03-10T23:59"))[today]).isEqualTo(PeriodCounts(taken = 2))
    }

    @Test
    fun `a dose logged for a time the schedule no longer has stays taken, and is prompted once if the time comes back`() {
        val ahead = log("2026-03-10T20:00")
        val edited = Instant.parse("2026-03-10T09:00:00Z")
        val removed = plan().withSchedule(ScheduleRule.Daily, listOf(at("08:00")), moment("2026-03-10T10:00"), edited)
        val readded = removed.withSchedule(ScheduleRule.Daily, listOf(at("08:00"), at("20:00")), moment("2026-03-10T11:00"), edited)

        val beside = dayDoses(listOf(removed), listOf(ahead), today, today, moment("2026-03-10T21:00")).getValue(today)
        val back = dayDoses(listOf(readded), listOf(ahead), today, today, moment("2026-03-10T21:00")).getValue(today)

        assertThat(beside.map { Triple(it.slotKey, it.standing, it.scheduled) }).containsExactly(
            Triple("2026-03-10T08:00", DoseStanding.NOT_LOGGED, true),
            Triple("2026-03-10T20:00", DoseStanding.TAKEN, false),
        ).inOrder()
        assertThat(back.map { Triple(it.slotKey, it.standing, it.scheduled) }).containsExactly(
            Triple("2026-03-10T08:00", DoseStanding.NOT_LOGGED, true),
            Triple("2026-03-10T20:00", DoseStanding.TAKEN, true),
        ).inOrder()
    }

    @Test
    fun `counts hold what came due, not what is still ahead, and a day with nothing to count is left out`() {
        val plans = listOf(plan(medication = medication(start = day("2026-03-09"))))
        val logs = listOf(log("2026-03-09T08:00", date = day("2026-03-09")), log("2026-03-09T20:00", DoseStatus.SKIPPED, date = day("2026-03-09")))

        val counts = doseCounts(plans, logs, day("2026-03-08"), day("2026-03-11"), moment("2026-03-10T12:00"))

        assertThat(counts).containsExactly(
            day("2026-03-09"), PeriodCounts(taken = 1, skipped = 1),
            day("2026-03-10"), PeriodCounts(notLogged = 1),
        )
        assertThat(counts.values.reduce(PeriodCounts::plus)).isEqualTo(PeriodCounts(taken = 1, skipped = 1, notLogged = 1))
    }

    @Test
    fun `a log of a medication that is deleted or unknown is not shown, and one taken back beside the schedule is not either`() {
        val deleted = plan(medication = medication("gone").copy(deletedAt = logged))
        val logs = listOf(
            log(DoseSlot.unscheduledKey("a"), medicationId = "gone"),
            log(DoseSlot.unscheduledKey("b"), medicationId = "never-seen"),
            log(DoseSlot.unscheduledKey("c"), DoseStatus.CLEARED),
        )

        assertThat(dayDoses(listOf(deleted, plan(ScheduleRule.AsNeeded)), logs, today, today, moment("2026-03-10T12:00"))).isEmpty()
    }

    @Test
    fun `a time on the clock is the day that puts it from six hours before the dose to eighteen after`() {
        fun taken(due: String, time: String) = takenMoment(moment(due), LocalTime.parse(time))

        // A little early, late the same evening, and after midnight for a dose of the night before.
        assertThat(taken("2026-03-10T08:00", "07:50")).isEqualTo(moment("2026-03-10T07:50"))
        assertThat(taken("2026-03-10T08:00", "22:00")).isEqualTo(moment("2026-03-10T22:00"))
        assertThat(taken("2026-03-10T23:30", "00:10")).isEqualTo(moment("2026-03-11T00:10"))
        // The window's two ends: six hours before is the same day, a minute more is the night after.
        assertThat(taken("2026-03-10T08:00", "02:00")).isEqualTo(moment("2026-03-10T02:00"))
        assertThat(taken("2026-03-10T08:00", "01:59")).isEqualTo(moment("2026-03-11T01:59"))
        // A dose in the small hours taken the evening before.
        assertThat(taken("2026-03-10T02:00", "21:00")).isEqualTo(moment("2026-03-09T21:00"))
    }
}
