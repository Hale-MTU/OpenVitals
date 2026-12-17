package tech.mmarca.openvitals.domain.medication

import com.google.common.truth.Truth.assertThat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.Created
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.at
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.day
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.medication
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.moment
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.plan
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.slotsOn

/** Which doses a schedule makes due. Days are counted on the calendar; only the due instant knows the clock. */
class MedicationOccurrencesTest {

    private val madrid = ZoneId.of("Europe/Madrid")

    @Test
    fun `every day has each time once, in the order they are due`() {
        val plan = plan(ScheduleRule.Daily, at("20:00"), at("08:00", quantity = 2.0))

        val due = plan.occurrences(day("2026-03-10"), day("2026-03-11"))

        assertThat(due.map { it.slot.key }).containsExactly("2026-03-10T08:00", "2026-03-10T20:00", "2026-03-11T08:00", "2026-03-11T20:00").inOrder()
        assertThat(due.map { it.quantity }).containsExactly(2.0, 1.0, 2.0, 1.0).inOrder()
        assertThat(due.map { it.medicationId }.distinct()).containsExactly("med-1")
    }

    @Test
    fun `nothing is due before the first day or after the last, and the last day is one of them`() {
        val plan = plan(medication = medication(start = day("2026-03-10"), end = day("2026-03-12")))

        assertThat(plan.slotsOn("2026-03-09")).isEmpty()
        assertThat(plan.slotsOn("2026-03-12")).containsExactly("2026-03-12T08:00", "2026-03-12T20:00")
        assertThat(plan.slotsOn("2026-03-13", "2026-04-13")).isEmpty()
        assertThat(plan.slotsOn("2026-03-01", "2026-03-31")).hasSize(6)
    }

    @Test
    fun `days of the week are the days picked, whatever day the week starts on`() {
        val weekdays = plan(ScheduleRule.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)), at("09:00"))
        val sundays = plan(ScheduleRule.Weekdays(setOf(DayOfWeek.SUNDAY)), at("09:00"))

        // 2026-03-09 is a Monday.
        assertThat(weekdays.slotsOn("2026-03-09", "2026-03-15")).containsExactly("2026-03-09T09:00", "2026-03-12T09:00").inOrder()
        assertThat(sundays.slotsOn("2026-03-09", "2026-03-22")).containsExactly("2026-03-15T09:00", "2026-03-22T09:00").inOrder()
    }

    @Test
    fun `every other day counts from its anchor, which is a dose day, and nothing is due before it`() {
        val plan = plan(ScheduleRule.EveryNDays(interval = 2, anchor = day("2026-03-10")), at("09:00"))
        val everyDay = plan(ScheduleRule.EveryNDays(interval = 1, anchor = day("2026-03-10")), at("09:00"))

        assertThat(plan.slotsOn("2026-03-01", "2026-03-15")).containsExactly("2026-03-10T09:00", "2026-03-12T09:00", "2026-03-14T09:00").inOrder()
        assertThat(everyDay.slotsOn("2026-03-09", "2026-03-12")).hasSize(3)
    }

    @Test
    fun `a cycle of 21 days on and 7 off has doses on days 1 to 21, none on 22 to 28, and starts again on day 29`() {
        val plan = plan(ScheduleRule.Cyclic(daysOn = 21, daysOff = 7, anchor = day("2026-03-01")), at("21:00"))

        assertThat(plan.slotsOn("2026-03-21")).hasSize(1)
        assertThat(plan.slotsOn("2026-03-22", "2026-03-28")).isEmpty()
        assertThat(plan.slotsOn("2026-03-29")).hasSize(1)
        assertThat(plan.slotsOn("2026-03-01", "2026-04-25")).hasSize(42)
    }

    @Test
    fun `a clock change never moves a dose day`() {
        // Spain's clocks go forward on 2026-03-29 and back on 2026-10-25.
        val everyOther = plan(ScheduleRule.EveryNDays(interval = 2, anchor = day("2026-03-27")), at("09:00"))
        val cycle = plan(ScheduleRule.Cyclic(daysOn = 2, daysOff = 1, anchor = day("2026-10-23")), at("09:00"), medication = medication(start = day("2026-10-01")))

        assertThat(everyOther.slotsOn("2026-03-27", "2026-04-01")).containsExactly("2026-03-27T09:00", "2026-03-29T09:00", "2026-03-31T09:00").inOrder()
        assertThat(cycle.slotsOn("2026-10-23", "2026-10-28").map { it.take(10) })
            .containsExactly("2026-10-23", "2026-10-24", "2026-10-26", "2026-10-27").inOrder()
    }

    @Test
    fun `a time the clock skips is due once, as much later as the clock jumped`() {
        val plan = plan(ScheduleRule.Daily, at("02:30"))

        val slot = plan.occurrences(day("2026-03-29"), day("2026-03-29")).single().slot

        assertThat(slot.key).isEqualTo("2026-03-29T02:30")
        assertThat(slot.dueAt(madrid)).isEqualTo(Instant.parse("2026-03-29T01:30:00Z"))
        assertThat(slot.dueAt(madrid).atZone(madrid).toLocalTime()).isEqualTo(LocalTime.of(3, 30))
    }

    @Test
    fun `a time the clock passes twice is due once, the first time`() {
        val plan = plan(ScheduleRule.Daily, at("02:30"), medication = medication(start = day("2026-10-01")))

        val due = plan.occurrences(day("2026-10-25"), day("2026-10-25"))

        assertThat(due).hasSize(1)
        // 02:30 summer time is 00:30 UTC; the second 02:30, an hour later, is not another dose.
        assertThat(due.single().slot.dueAt(madrid)).isEqualTo(Instant.parse("2026-10-25T00:30:00Z"))
    }

    @Test
    fun `the same slot is due at a different instant in a different zone, and keeps its key`() {
        val slot = DoseSlot(day("2026-06-01"), LocalTime.of(8, 0))

        assertThat(slot.dueAt(madrid)).isEqualTo(Instant.parse("2026-06-01T06:00:00Z"))
        assertThat(slot.dueAt(ZoneId.of("America/New_York"))).isEqualTo(Instant.parse("2026-06-01T12:00:00Z"))
        assertThat(DoseSlot.parse(slot.key)).isEqualTo(slot)
    }

    @Test
    fun `a key reads back as its slot, and the key of an unscheduled dose as none`() {
        assertThat(DoseSlot.parse("2026-12-03T08:00")).isEqualTo(DoseSlot(day("2026-12-03"), LocalTime.of(8, 0)))
        assertThat(DoseSlot.parse(DoseSlot.unscheduledKey("0b9d"))).isNull()
        assertThat(DoseSlot.parse("2026-12-03T08:00:30")).isNull()
        assertThat(DoseSlot.parse("yesterday")).isNull()
        assertThat(listOf("2026-12-03T20:00", "2026-12-03T08:00", "2026-12-02T23:59").sorted().first()).isEqualTo("2026-12-02T23:59")
    }

    @Test
    fun `an as-needed medication and a deleted one have nothing due`() {
        val asNeeded = plan(ScheduleRule.AsNeeded)
        val deleted = plan().let { it.copy(medication = it.medication.copy(deletedAt = Instant.parse("2026-03-05T10:00:00Z"))) }

        assertThat(asNeeded.slotsOn("2026-03-01", "2026-03-31")).isEmpty()
        assertThat(asNeeded.nextOccurrenceAfter(moment("2026-03-10T10:00"))).isNull()
        assertThat(deleted.slotsOn("2026-03-01", "2026-03-31")).isEmpty()
    }

    @Test
    fun `the next dose is the first one after the moment, not one due at it`() {
        val plan = plan()

        assertThat(plan.nextOccurrenceAfter(moment("2026-03-10T07:59"))?.slot?.key).isEqualTo("2026-03-10T08:00")
        assertThat(plan.nextOccurrenceAfter(moment("2026-03-10T08:00"))?.slot?.key).isEqualTo("2026-03-10T20:00")
        assertThat(plan.nextOccurrenceAfter(moment("2026-03-10T20:00"))?.slot?.key).isEqualTo("2026-03-11T08:00")
    }

    @Test
    fun `the next dose is found across a long pause, before a start still ahead, and never after the last day`() {
        val longCycle = plan(ScheduleRule.Cyclic(daysOn = 1, daysOff = 365, anchor = day("2026-03-01")), at("09:00"))
        val ahead = plan(ScheduleRule.EveryNDays(interval = 365, anchor = day("2029-01-01")), at("09:00"))
        val future = plan(medication = medication(start = day("2030-05-01")))
        val ended = plan(medication = medication(end = day("2026-03-10")))

        assertThat(longCycle.nextOccurrenceAfter(moment("2026-03-01T09:00"))?.slot?.key).isEqualTo("2027-03-02T09:00")
        assertThat(ahead.nextOccurrenceAfter(moment("2026-03-10T10:00"))?.slot?.key).isEqualTo("2029-01-01T09:00")
        assertThat(future.nextOccurrenceAfter(moment("2026-03-10T10:00"))?.slot?.key).isEqualTo("2030-05-01T08:00")
        assertThat(ended.nextOccurrenceAfter(moment("2026-03-10T19:59"))?.slot?.key).isEqualTo("2026-03-10T20:00")
        assertThat(ended.nextOccurrenceAfter(moment("2026-03-10T20:00"))).isNull()
    }

    @Test
    fun `doses before tracking began are those of its first day before its first minute, and only those`() {
        val tuesday = day("2026-03-10")
        val added = MedicationPlan(
            medication(start = tuesday),
            listOf(firstSchedule(tuesday, ScheduleRule.Daily, listOf(at("08:00"), at("10:15"), at("20:00")), now = moment("2026-03-10T10:15:20"))),
        )

        assertThat(added.earlyOccurrences(day("2026-03-09"), day("2026-03-11")).map { it.slot.key })
            .containsExactly("2026-03-10T08:00", "2026-03-10T10:15").inOrder()
        assertThat(added.slotsOn("2026-03-10")).containsExactly("2026-03-10T20:00")
        assertThat(added.earlyOccurrences(day("2026-03-11"), day("2026-03-12"))).isEmpty()
        // A start on a day ahead begins at its midnight, so nothing comes before it.
        val ahead = MedicationPlan(
            medication(start = day("2026-03-12")),
            listOf(firstSchedule(day("2026-03-12"), ScheduleRule.Daily, listOf(at("08:00")), now = moment("2026-03-10T10:15"))),
        )
        assertThat(ahead.earlyOccurrences(tuesday, day("2026-03-12"))).isEmpty()
        // A day the rule leaves out has none, and neither has a deleted medication.
        val mondays = added.copy(versions = listOf(added.versions.single().copy(rule = ScheduleRule.Weekdays(setOf(DayOfWeek.MONDAY)))))
        assertThat(mondays.earlyOccurrences(tuesday, tuesday)).isEmpty()
        assertThat(added.copy(medication = added.medication.copy(deletedAt = Created)).earlyOccurrences(tuesday, tuesday)).isEmpty()
    }

    @Test
    fun `two versions that overlap still make a dose due once`() {
        val plan = plan().let { it.copy(versions = it.versions + it.versions.single().copy(effectiveFrom = moment("2026-03-05T00:00"))) }

        assertThat(plan.slotsOn("2026-03-10")).containsExactly("2026-03-10T08:00", "2026-03-10T20:00").inOrder()
    }
}
