package tech.mmarca.openvitals.domain.medication

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.time.Instant
import java.time.LocalTime
import kotlin.random.Random
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.Start
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.at
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.day
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.medication
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.moment
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.plan
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.slotsOn

/** An edit starts a new schedule from the next minute and leaves the past as it was. */
class MedicationScheduleEditsTest {

    private val edited = Instant.parse("2026-03-10T07:30:00Z")

    @Test
    fun `a medication added today has nothing due before it was added`() {
        val first = firstSchedule(Start, ScheduleRule.Daily, listOf(at("20:00:45"), at("08:00")), now = moment("2026-03-10T10:15:20"))
        val plan = MedicationPlan(medication(), listOf(first))

        assertThat(first.effectiveFrom).isEqualTo(moment("2026-03-10T10:16"))
        assertThat(first.times.map { it.time }).containsExactly(LocalTime.of(8, 0), LocalTime.of(20, 0)).inOrder()
        assertThat(plan.slotsOn("2026-03-01", "2026-03-11")).containsExactly("2026-03-10T20:00", "2026-03-11T08:00", "2026-03-11T20:00").inOrder()
    }

    @Test
    fun `a medication that starts on a day ahead is due from the start of that day`() {
        val first = firstSchedule(day("2026-03-12"), ScheduleRule.Daily, listOf(at("08:00")), now = moment("2026-03-10T10:15"))

        assertThat(first.effectiveFrom).isEqualTo(moment("2026-03-12T00:00"))
    }

    @Test
    fun `an edit that removes the evening dose leaves this morning's as it was and tonight's gone`() {
        val plan = plan().withSchedule(ScheduleRule.Daily, listOf(at("08:00")), now = moment("2026-03-10T08:30"), editedAt = edited)

        assertThat(plan.slotsOn("2026-03-09", "2026-03-11"))
            .containsExactly("2026-03-09T08:00", "2026-03-09T20:00", "2026-03-10T08:00", "2026-03-11T08:00").inOrder()
        assertThat(plan.versions.map { it.effectiveTo }).containsExactly(moment("2026-03-10T08:31"), null).inOrder()
        assertThat(plan.medication.updatedAt).isEqualTo(edited)
    }

    @Test
    fun `a dose due in the minute of the edit stays with the schedule it came due under`() {
        val plan = plan(ScheduleRule.Daily, at("08:00", quantity = 2.0))
            .withSchedule(ScheduleRule.Daily, listOf(at("08:00", quantity = 1.0)), now = moment("2026-03-10T08:00:30"), editedAt = edited)

        val due = plan.occurrences(day("2026-03-10"), day("2026-03-11"))

        assertThat(due.map { it.slot.key to it.quantity }).containsExactly("2026-03-10T08:00" to 2.0, "2026-03-11T08:00" to 1.0).inOrder()
    }

    @Test
    fun `a time added earlier in the day is not due in the past`() {
        val plan = plan(ScheduleRule.Daily, at("20:00"))
            .withSchedule(ScheduleRule.Daily, listOf(at("08:00"), at("20:00")), now = moment("2026-03-10T12:00"), editedAt = edited)

        assertThat(plan.slotsOn("2026-03-10", "2026-03-11")).containsExactly("2026-03-10T20:00", "2026-03-11T08:00", "2026-03-11T20:00").inOrder()
    }

    @Test
    fun `an edit of the times does not restart a cycle or an every-other-day count`() {
        val cycle = ScheduleRule.Cyclic(daysOn = 21, daysOff = 7, anchor = Start)
        val plan = plan(cycle, at("21:00")).withSchedule(cycle, listOf(at("22:00")), now = moment("2026-03-20T12:00"), editedAt = edited)

        assertThat(plan.slotsOn("2026-03-20", "2026-03-22")).containsExactly("2026-03-20T22:00", "2026-03-21T22:00").inOrder()
        assertThat(plan.slotsOn("2026-03-29")).containsExactly("2026-03-29T22:00")
    }

    @Test
    fun `two edits in the same minute leave one new version, the second`() {
        val plan = plan()
            .withSchedule(ScheduleRule.Daily, listOf(at("09:00")), now = moment("2026-03-10T08:30:05"), editedAt = edited)
            .withSchedule(ScheduleRule.Daily, listOf(at("10:00")), now = moment("2026-03-10T08:30:50"), editedAt = edited)

        assertThat(plan.versions).hasSize(2)
        assertThat(plan.current?.times?.single()?.time).isEqualTo(LocalTime.of(10, 0))
        assertThat(plan.slotsOn("2026-03-10")).containsExactly("2026-03-10T08:00", "2026-03-10T10:00").inOrder()
    }

    @Test
    fun `nothing comes due after a medication is archived, and taking it up again leaves no doses in between`() {
        val archived = plan().archived(now = moment("2026-03-10T12:00"), editedAt = edited)
        val resumed = archived.unarchived(now = moment("2026-03-20T12:00"), editedAt = edited.plusSeconds(60))

        assertThat(archived.medication.isArchived).isTrue()
        assertThat(archived.current).isNull()
        assertThat(archived.slotsOn("2026-03-10", "2026-03-31")).containsExactly("2026-03-10T08:00")
        assertThat(archived.nextOccurrenceAfter(moment("2026-03-10T12:00"))).isNull()
        assertThat(resumed.medication.isArchived).isFalse()
        assertThat(resumed.slotsOn("2026-03-10", "2026-03-21"))
            .containsExactly("2026-03-10T08:00", "2026-03-20T20:00", "2026-03-21T08:00", "2026-03-21T20:00").inOrder()
    }

    @Test
    fun `changing to as needed ends the due doses, and the amount it is offered with travels with the schedule`() {
        val plan = plan().withSchedule(ScheduleRule.AsNeeded, emptyList(), now = moment("2026-03-10T12:00"), editedAt = edited, asNeededQuantity = 2.0)

        assertThat(plan.isAsNeeded).isTrue()
        assertThat(plan.current?.asNeededQuantity).isEqualTo(2.0)
        assertThat(plan.slotsOn("2026-03-10", "2026-03-12")).containsExactly("2026-03-10T08:00")
    }

    @Test
    fun `whatever the edits, versions never overlap, at most one is open, and no slot is due twice`() {
        val random = Random(410)
        repeat(200) { round ->
            var plan = plan()
            var now = moment("2026-03-02T06:00")
            repeat(12) {
                now = now.plusMinutes(random.nextLong(0, 3 * 24 * 60))
                plan = when (random.nextInt(4)) {
                    0 -> plan.archived(now, edited)
                    1 -> plan.unarchived(now, edited)
                    2 -> plan.withSchedule(ScheduleRule.EveryNDays(random.nextInt(2, 5), Start), listOf(at("07:15"), at("19:45")), now, edited)
                    else -> plan.withSchedule(ScheduleRule.Daily, listOf(at("08:00"), at("14:00"), at("20:00")), now, edited)
                }
            }

            val versions = plan.versions
            assertWithMessage("round $round: ordered").that(versions.map { it.effectiveFrom }).isInStrictOrder()
            assertWithMessage("round $round: open").that(versions.count { it.isOpen }).isAtMost(1)
            versions.zipWithNext().forEach { (earlier, later) ->
                assertWithMessage("round $round: overlap").that(earlier.effectiveTo!!.isAfter(later.effectiveFrom)).isFalse()
            }
            val slots = plan.slotsOn("2026-03-01", "2026-05-31")
            assertWithMessage("round $round: twice").that(slots).containsNoDuplicates()
        }
    }
}
