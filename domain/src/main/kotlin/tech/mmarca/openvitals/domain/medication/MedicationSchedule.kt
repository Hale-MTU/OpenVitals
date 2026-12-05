package tech.mmarca.openvitals.domain.medication

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Which days a medication is taken on. Days are counted on the calendar, so a clock change never moves one. */
sealed interface ScheduleRule {
    fun matches(date: LocalDate): Boolean

    data object Daily : ScheduleRule {
        override fun matches(date: LocalDate): Boolean = true
    }

    data class Weekdays(val days: Set<DayOfWeek>) : ScheduleRule {
        override fun matches(date: LocalDate): Boolean = date.dayOfWeek in days
    }

    /** Every [interval] days, counted from [anchor], which is itself a dose day. Nothing is due before it. */
    data class EveryNDays(val interval: Int, val anchor: LocalDate) : ScheduleRule {
        override fun matches(date: LocalDate): Boolean {
            val since = ChronoUnit.DAYS.between(anchor, date)
            return interval > 0 && since >= 0 && since % interval == 0L
        }
    }

    /** [daysOn] days of doses, then [daysOff] days of none, repeating from [anchor], the first day on. */
    data class Cyclic(val daysOn: Int, val daysOff: Int, val anchor: LocalDate) : ScheduleRule {
        override fun matches(date: LocalDate): Boolean {
            val since = ChronoUnit.DAYS.between(anchor, date)
            return daysOn > 0 && daysOff >= 0 && since >= 0 && since % (daysOn + daysOff) < daysOn
        }
    }

    /** Taken when needed: no dose is ever due, and none is ever missed. */
    data object AsNeeded : ScheduleRule {
        override fun matches(date: LocalDate): Boolean = false
    }

    companion object {
        /** An interval of one is every day, which has its own rule. */
        val IntervalRange = 2..365

        /** Days on, and days off. Together they bound how far ahead the next dose can lie. */
        val CycleDaysRange = 1..365
    }
}

/** One dose of the day: the time on the phone's clock, and how many units. */
data class DoseTime(val time: LocalTime, val quantity: Double = 1.0)

/**
 * A schedule as it stood from [effectiveFrom] until [effectiveTo], or still stands when that is
 * null. Both are local date-times; the end is not included. An edit never changes a version: it
 * closes one and opens the next, so a past day keeps the doses that were due on it.
 * [asNeededQuantity] is the amount an as-needed dose is offered with.
 */
data class ScheduleVersion(
    val effectiveFrom: LocalDateTime,
    val rule: ScheduleRule,
    val times: List<DoseTime> = emptyList(),
    val effectiveTo: LocalDateTime? = null,
    val asNeededQuantity: Double? = null,
) {
    val isOpen: Boolean get() = effectiveTo == null

    fun contains(at: LocalDateTime): Boolean = !at.isBefore(effectiveFrom) && (effectiveTo == null || at.isBefore(effectiveTo))
}

/** A medication with every version of its schedule, oldest first. */
data class MedicationPlan(val medication: Medication, val versions: List<ScheduleVersion> = emptyList()) {
    /** The schedule in force, when one is: an archived medication has none. */
    val current: ScheduleVersion? get() = versions.lastOrNull { it.isOpen }

    val isAsNeeded: Boolean get() = current?.rule == ScheduleRule.AsNeeded
}
