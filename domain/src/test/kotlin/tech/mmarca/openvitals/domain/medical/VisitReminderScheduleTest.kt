package tech.mmarca.openvitals.domain.medical

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Test

class VisitReminderScheduleTest {

    private val zone = ZoneId.of("Europe/Madrid")
    private val setAt = Instant.parse("2026-09-01T10:00:00Z")
    private val visit = LocalDate.of(2027, 3, 15)

    private fun at(text: String): ZonedDateTime = ZonedDateTime.of(java.time.LocalDateTime.parse(text), zone)

    private fun reminder(lead: VisitReminderLead, id: String = "v1") = VisitReminder.of(id, visit, lead, setAt)

    @Test
    fun `a lead counts back from the visit in its own unit`() {
        assertThat(VisitReminderLead(10, ReminderLeadUnit.DAYS).before(visit)).isEqualTo(LocalDate.of(2027, 3, 5))
        assertThat(VisitReminderLead(2, ReminderLeadUnit.WEEKS).before(visit)).isEqualTo(LocalDate.of(2027, 3, 1))
        assertThat(VisitReminderLead(1, ReminderLeadUnit.MONTHS).before(visit)).isEqualTo(LocalDate.of(2027, 2, 15))
        // A month that has no such day ends on its last one.
        assertThat(VisitReminderLead(1, ReminderLeadUnit.MONTHS).before(LocalDate.of(2027, 3, 31))).isEqualTo(LocalDate.of(2027, 2, 28))
        assertThat(VisitReminderLead(0, ReminderLeadUnit.DAYS).isValid).isFalse()
    }

    @Test
    fun `a reminder comes on the morning of its day and is then looked for no more`() {
        val month = reminder(VisitReminderLead(1, ReminderLeadUnit.MONTHS))
        val week = reminder(VisitReminderLead(1, ReminderLeadUnit.WEEKS), id = "v2")
        val both = listOf(month, week)

        assertThat(VisitReminderSchedule.due(both, at("2027-02-15T08:59:00"))).isEmpty()
        assertThat(VisitReminderSchedule.nextAt(both, at("2027-02-15T08:59:00"))).isEqualTo(at("2027-02-15T09:00:00"))
        assertThat(VisitReminderSchedule.due(both, at("2027-02-15T09:00:00"))).containsExactly(month)

        val shown = listOf(month.copy(notifiedAt = Instant.parse("2027-02-15T08:00:05Z")), week)
        assertThat(VisitReminderSchedule.due(shown, at("2027-02-20T12:00:00"))).isEmpty()
        assertThat(VisitReminderSchedule.nextAt(shown, at("2027-02-20T12:00:00"))).isEqualTo(at("2027-03-08T09:00:00"))
    }

    @Test
    fun `a reminder missed while the phone was off still comes`() {
        val month = reminder(VisitReminderLead(1, ReminderLeadUnit.MONTHS))

        assertThat(VisitReminderSchedule.due(listOf(month), at("2027-02-19T18:00:00"))).containsExactly(month)
        assertThat(VisitReminderSchedule.nextAt(listOf(month), at("2027-02-19T18:00:00"))).isNull()
    }

    @Test
    fun `a reminder set for a day already past, or removed, never comes`() {
        val late = VisitReminder.of("v1", LocalDate.of(2026, 9, 10), VisitReminderLead(1, ReminderLeadUnit.MONTHS), setAt)
        val sameDay = VisitReminder.of("v2", LocalDate.of(2026, 9, 8), VisitReminderLead(1, ReminderLeadUnit.WEEKS), setAt)
        val removed = VisitReminder.removed("v3", setAt)
        val now = at("2026-09-01T12:30:00")

        assertThat(VisitReminderSchedule.due(listOf(late, sameDay, removed), now)).containsExactly(sameDay)
        assertThat(VisitReminderSchedule.nextAt(listOf(late, removed), now)).isNull()
        assertThat(removed.isRemoved).isTrue()
    }

    @Test
    fun `a follow-up is a planned visit with the same doctor and clinic, months after the one it follows`() {
        val doctor = ManualReference(ManualReference.Practitioner, "Dr Okafor", "p-1")
        val clinic = ManualReference(ManualReference.Organization, "St. Mary's", "o-1")
        val seen = ManualRecordDraft(
            ManualRecordKind.VISIT,
            name = "Cardiology check",
            status = "finished",
            date = LocalDate.of(2026, 8, 31),
            detail = "Palpitations",
            setting = "VR",
            doctor = doctor,
            organization = clinic,
        )

        val followUp = seen.followUp(today = LocalDate.of(2026, 9, 1))

        assertThat(followUp).isEqualTo(
            ManualRecordDraft(
                ManualRecordKind.VISIT,
                name = "Cardiology check",
                status = "planned",
                date = LocalDate.of(2027, 2, 28),
                setting = "VR",
                doctor = doctor,
                organization = clinic,
            ),
        )
        assertThat(followUp.isComplete(LocalDate.of(2026, 9, 1))).isTrue()
    }

    @Test
    fun `a repeating visit's next one comes once its day is over, on the first date not already past`() {
        val checkUp = LocalDate.of(2026, 1, 31)

        assertThat(VisitRepeats.nextDate(checkUp, 12, today = checkUp)).isNull()
        assertThat(VisitRepeats.nextDate(checkUp, 12, today = checkUp.plusDays(1))).isEqualTo(LocalDate.of(2027, 1, 31))
        // Months away from the app skip the dates already gone, counted from the first, so the 31st is kept.
        assertThat(VisitRepeats.nextDate(checkUp, 3, today = LocalDate.of(2026, 8, 1))).isEqualTo(LocalDate.of(2026, 10, 31))
        assertThat(VisitRepeats.nextDate(checkUp, 0, today = LocalDate.of(2026, 8, 1))).isNull()
    }

    @Test
    fun `the next visit is the same one planned anew, with no time, under an id every phone agrees on`() {
        val seen = ManualRecordDraft(
            ManualRecordKind.VISIT,
            name = "Annual check-up",
            status = "finished",
            date = LocalDate.of(2026, 3, 10),
            time = java.time.LocalTime.of(9, 30),
            detail = "Yearly",
            doctor = ManualReference(ManualReference.Practitioner, "Dr Okafor", "p-1"),
        )

        assertThat(VisitRepeats.next(seen, LocalDate.of(2027, 3, 10)))
            .isEqualTo(seen.copy(status = "planned", date = LocalDate.of(2027, 3, 10), time = null))
        assertThat(VisitRepeats.nextId("v1")).isEqualTo(VisitRepeats.nextId("v1"))
        assertThat(VisitRepeats.nextId("v1")).isNotEqualTo(VisitRepeats.nextId("v2"))
    }

    @Test
    fun `a row that only repeats is kept, and loses nothing when its reminder goes`() {
        val repeating = VisitReminder.of("v1", visit, lead = null, now = setAt, repeatMonths = 12)
        val both = VisitReminder.of("v1", visit, VisitReminderLead(1, ReminderLeadUnit.MONTHS), setAt, repeatMonths = 12)

        assertThat(repeating.isRemoved).isFalse()
        assertThat(repeating.hasReminder).isFalse()
        assertThat(both.withoutReminder(setAt)).isEqualTo(repeating)
        assertThat(VisitReminderSchedule.nextAt(listOf(repeating), at("2026-09-01T12:00:00"))).isNull()
    }
}
