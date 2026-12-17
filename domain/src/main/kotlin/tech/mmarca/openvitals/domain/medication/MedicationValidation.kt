package tech.mmarca.openvitals.domain.medication

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** What stops a medication or its schedule from being saved. The editor names each beside its field. */
enum class MedicationProblem {
    NAME_MISSING,
    END_BEFORE_START,
    NO_TIMES,
    DUPLICATE_TIME,
    QUANTITY_NOT_POSITIVE,
    NO_DAYS,
    INTERVAL_OUT_OF_RANGE,
    CYCLE_OUT_OF_RANGE,

    /** A nutrient's amount is not a number above zero, or is more than Health Connect takes. */
    NUTRIENT_AMOUNT,

    /** The units left, or the number to say they are running low at, is not a number of zero or more. */
    SUPPLY_AMOUNT,

    /** A strength is typed and is not a number above zero. */
    STRENGTH_NOT_POSITIVE,
}

/** A medication needs a name, and ends no earlier than it starts. */
fun medicationProblems(name: String, startDate: LocalDate, endDate: LocalDate?): Set<MedicationProblem> = buildSet {
    if (name.isBlank()) add(MedicationProblem.NAME_MISSING)
    if (endDate != null && endDate.isBefore(startDate)) add(MedicationProblem.END_BEFORE_START)
}

/**
 * A schedule with dose days needs at least one time, no time twice, and an amount above zero at
 * each. Two doses at the same minute would be one slot, so the second could never be logged.
 * An as-needed schedule has no times; its offered amount, when set, is above zero.
 */
fun scheduleProblems(rule: ScheduleRule, times: List<DoseTime>, asNeededQuantity: Double? = null): Set<MedicationProblem> = buildSet {
    when (rule) {
        ScheduleRule.AsNeeded -> if (asNeededQuantity != null && asNeededQuantity.isNotAnAmount()) add(MedicationProblem.QUANTITY_NOT_POSITIVE)
        ScheduleRule.Daily -> Unit
        is ScheduleRule.Weekdays -> if (rule.days.isEmpty()) add(MedicationProblem.NO_DAYS)
        is ScheduleRule.EveryNDays -> if (rule.interval !in ScheduleRule.IntervalRange) add(MedicationProblem.INTERVAL_OUT_OF_RANGE)
        is ScheduleRule.Cyclic ->
            if (rule.daysOn !in ScheduleRule.CycleDaysRange || rule.daysOff !in ScheduleRule.CycleDaysRange) add(MedicationProblem.CYCLE_OUT_OF_RANGE)
    }
    if (rule == ScheduleRule.AsNeeded) return@buildSet
    if (times.isEmpty()) add(MedicationProblem.NO_TIMES)
    if (times.map { it.time.truncatedTo(ChronoUnit.MINUTES) }.toSet().size != times.size) add(MedicationProblem.DUPLICATE_TIME)
    if (times.any { it.quantity.isNotAnAmount() }) add(MedicationProblem.QUANTITY_NOT_POSITIVE)
}

/** What is left at home can be nothing, but not less. Null is a field left blank. */
fun supplyProblems(left: Double?, remindAt: Double?): Set<MedicationProblem> =
    if (listOfNotNull(left, remindAt).all { it.isFinite() && it >= 0.0 }) emptySet() else setOf(MedicationProblem.SUPPLY_AMOUNT)

private fun Double.isNotAnAmount(): Boolean = isNaN() || isInfinite() || this <= 0.0
