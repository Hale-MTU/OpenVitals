package tech.mmarca.openvitals.domain.medical

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** The units a reminder's lead is counted in. [code] is what is stored and what travels in a sync. */
enum class ReminderLeadUnit(val code: String) {
    DAYS("d"),
    WEEKS("wk"),
    MONTHS("mo"),
    ;

    companion object {
        fun of(code: String?): ReminderLeadUnit? = entries.firstOrNull { it.code == code }
    }
}

/** How long before a planned visit its reminder comes: [count] [unit]s. */
data class VisitReminderLead(val count: Int, val unit: ReminderLeadUnit) {
    val isValid: Boolean get() = count in 1..MaxCount

    /** The day the reminder comes for a visit on [visitDate]. */
    fun before(visitDate: LocalDate): LocalDate = when (unit) {
        ReminderLeadUnit.DAYS -> visitDate.minusDays(count.toLong())
        ReminderLeadUnit.WEEKS -> visitDate.minusWeeks(count.toLong())
        ReminderLeadUnit.MONTHS -> visitDate.minusMonths(count.toLong())
    }

    companion object {
        const val MaxCount = 730

        /** The leads the form offers before a custom one. */
        val Presets: List<VisitReminderLead> = listOf(
            VisitReminderLead(1, ReminderLeadUnit.WEEKS),
            VisitReminderLead(2, ReminderLeadUnit.WEEKS),
            VisitReminderLead(1, ReminderLeadUnit.MONTHS),
        )
    }
}

/**
 * The reminder to book a planned visit. [visitId] is the visit's id in the manual source, the
 * same on every phone the visit is synced to. [lead] and [remindOn] are null once the reminder
 * is removed: the row stays, so a sync does not bring the reminder back. [updatedAt] is when it
 * was last set or removed. [notifiedAt] is when this phone showed it, and is this phone's own.
 */
data class VisitReminder(
    val visitId: String,
    val lead: VisitReminderLead?,
    val remindOn: LocalDate?,
    val updatedAt: Instant,
    val notifiedAt: Instant? = null,
) {
    val isRemoved: Boolean get() = lead == null || remindOn == null

    companion object {
        /** The reminder for a visit on [visitDate], set at [now]. */
        fun of(visitId: String, visitDate: LocalDate, lead: VisitReminderLead, now: Instant): VisitReminder =
            VisitReminder(visitId, lead, lead.before(visitDate), updatedAt = now)

        fun removed(visitId: String, now: Instant): VisitReminder = VisitReminder(visitId, lead = null, remindOn = null, updatedAt = now)
    }
}

/** When visit reminders come. Pure, so the controller only shows and arms what this says. */
object VisitReminderSchedule {
    /** Reminders come in the morning of their day, by the phone's own clock. */
    val TimeOfDay: LocalTime = LocalTime.of(9, 0)

    /**
     * Whether [reminder] still has something to say at [now]: it is set and this phone has not
     * shown it. One set for a day that had already passed when it was set never comes: asking for
     * a month's notice of a visit two weeks away is not a request to be told at once.
     */
    fun isPending(reminder: VisitReminder, now: ZonedDateTime): Boolean {
        val remindOn = reminder.remindOn ?: return false
        if (reminder.lead == null || reminder.notifiedAt != null) return false
        return !remindOn.isBefore(reminder.updatedAt.atZone(now.zone).toLocalDate())
    }

    /** The reminders to show at [now]: pending ones whose morning has come, a missed one included. */
    fun due(reminders: List<VisitReminder>, now: ZonedDateTime): List<VisitReminder> =
        reminders.filter { isPending(it, now) && !at(it, now).isAfter(now) }

    /** When to look again: the earliest morning still ahead, or null when nothing is pending. */
    fun nextAt(reminders: List<VisitReminder>, now: ZonedDateTime): ZonedDateTime? =
        reminders.filter { isPending(it, now) }.map { at(it, now) }.filter { it.isAfter(now) }.minOrNull()

    private fun at(reminder: VisitReminder, now: ZonedDateTime): ZonedDateTime =
        checkNotNull(reminder.remindOn).atTime(TimeOfDay).atZone(now.zone)
}

/** The intervals, in months, the form offers a follow-up at, counted from the visit it follows. */
val FollowUpMonths: List<Int> = listOf(1, 3, 6, 12)

/**
 * The visit planned to follow this one: the same kind of visit with the same doctor, clinic and
 * place, [months] after it, or after [today] when this visit has no date. The reason is left
 * out, as a follow-up has its own.
 */
fun ManualRecordDraft.followUp(today: LocalDate, months: Int = 6): ManualRecordDraft = ManualRecordDraft(
    kind = ManualRecordKind.VISIT,
    name = name,
    status = "planned",
    date = (date ?: today).plusMonths(months.toLong()),
    code = code,
    setting = setting,
    doctor = doctor,
    organization = organization,
    place = place,
)
