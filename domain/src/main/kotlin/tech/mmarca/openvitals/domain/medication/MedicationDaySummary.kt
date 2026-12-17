package tech.mmarca.openvitals.domain.medication

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

/** What the user said of a dose. [CLEARED] is a log taken back: it stands as if nothing was said. */
enum class DoseStatus { TAKEN, SKIPPED, CLEARED }

/**
 * What was logged for one dose. [slot] is a [DoseSlot.key] for a scheduled dose, or an
 * unscheduled key for one taken as needed. [date] is the day it counts on. [takenAt] is when it
 * was taken, with the clock's offset then in [zoneOffsetSeconds], so it shows at the time the
 * person saw wherever the phone is now. [updatedAt] lets the newer edit win across phones.
 */
data class DoseLog(
    val medicationId: String,
    val slot: String,
    val date: LocalDate,
    val status: DoseStatus,
    val updatedAt: Instant,
    val quantity: Double? = null,
    val takenAt: Instant? = null,
    val zoneOffsetSeconds: Int? = null,
) {
    /** The time on the clock when it was taken, where that was recorded. */
    val takenTime: LocalTime?
        get() = takenAt?.let { at -> zoneOffsetSeconds?.let { at.atOffset(ZoneOffset.ofTotalSeconds(it)).toLocalTime() } }
}

/**
 * When a dose due at [due] was taken, given only the time on the clock the user remembers. It is
 * the day that puts [time] between six hours before the dose and eighteen after it: a dose of
 * 23:30 taken at 00:10 was taken the next day, and one of 08:00 taken at 22:00 the same day.
 */
fun takenMoment(due: LocalDateTime, time: LocalTime): LocalDateTime {
    val earliest = due.minusHours(EarliestHoursBefore)
    val thatDay = earliest.toLocalDate().atTime(time)
    return if (thatDay.isBefore(earliest)) thatDay.plusDays(1) else thatDay
}

private const val EarliestHoursBefore = 6L

/**
 * How a dose stands. A missed dose is one that came due and has no log; nothing stores a miss.
 * [EARLY] is a dose of the day a medication was added, due before it was: it can be logged, and
 * left alone it is neither missed nor counted.
 */
enum class DoseStanding { TAKEN, SKIPPED, NOT_LOGGED, UPCOMING, EARLY }

/**
 * One dose on a day. [slot] is when it was due, null for one that was not scheduled. [quantity] is
 * what was logged, else what the schedule asks for. [scheduled] is false for a dose taken as
 * needed, and for one logged for a time the schedule no longer has.
 */
data class DayDose(
    val medicationId: String,
    val slotKey: String,
    val slot: DoseSlot?,
    val standing: DoseStanding,
    val quantity: Double?,
    val scheduled: Boolean,
    val log: DoseLog? = null,
) {
    /** Where the dose sits in the day: when it was due, else when it was taken. */
    val time: LocalTime? get() = slot?.time ?: log?.takenTime
}

/** Taken, skipped and not logged doses. Counts only: no share of doses taken is worked out from them. */
data class PeriodCounts(val taken: Int = 0, val skipped: Int = 0, val notLogged: Int = 0) {
    val total: Int get() = taken + skipped + notLogged

    operator fun plus(other: PeriodCounts): PeriodCounts =
        PeriodCounts(taken + other.taken, skipped + other.skipped, notLogged + other.notLogged)
}

/**
 * The doses of each day from [from] to [to], both included, in the order of the day. Every dose
 * the schedules make due is there, with what was logged for it; one still ahead of [now] is
 * upcoming, and one that has come due without a log is not logged. The doses due on the day a
 * medication was added, before it was, are there too, as early ones. A log that matches no due
 * dose is there too: a dose taken as needed, or one logged for a time since removed from the
 * schedule, which stays taken. A log taken back with nothing due behind it is not.
 */
fun dayDoses(
    plans: List<MedicationPlan>,
    logs: List<DoseLog>,
    from: LocalDate,
    to: LocalDate,
    now: LocalDateTime,
): Map<LocalDate, List<DayDose>> {
    val logged = logs.associateBy { it.medicationId to it.slot }
    val matched = mutableSetOf<Pair<String, String>>()
    val occurrences = plans.flatMap { plan ->
        plan.occurrences(from, to).map { it to false } + plan.earlyOccurrences(from, to).map { it to true }
    }
    val due = occurrences.map { (occurrence, early) ->
        val key = occurrence.medicationId to occurrence.slot.key
        val log = logged[key]?.also { matched += key }
        DayDose(
            medicationId = occurrence.medicationId,
            slotKey = occurrence.slot.key,
            slot = occurrence.slot,
            standing = when (log?.status) {
                DoseStatus.TAKEN -> DoseStanding.TAKEN
                DoseStatus.SKIPPED -> DoseStanding.SKIPPED
                DoseStatus.CLEARED, null -> when {
                    early -> DoseStanding.EARLY
                    occurrence.slot.at.isAfter(now) -> DoseStanding.UPCOMING
                    else -> DoseStanding.NOT_LOGGED
                }
            },
            quantity = log?.takeIf { it.status == DoseStatus.TAKEN }?.quantity ?: occurrence.quantity,
            scheduled = true,
            log = log,
        ) to occurrence.slot.date
    }
    val known = plans.filterNot { it.medication.isDeleted }.map { it.medication.id }.toSet()
    val beside = logs.filter { log ->
        log.status != DoseStatus.CLEARED && log.medicationId in known && (log.medicationId to log.slot) !in matched &&
            !log.date.isBefore(from) && !log.date.isAfter(to)
    }.map { log ->
        DayDose(
            medicationId = log.medicationId,
            slotKey = log.slot,
            slot = DoseSlot.parse(log.slot),
            standing = if (log.status == DoseStatus.TAKEN) DoseStanding.TAKEN else DoseStanding.SKIPPED,
            quantity = log.quantity,
            scheduled = false,
            log = log,
        ) to log.date
    }
    return (due + beside).groupBy({ it.second }, { it.first })
        .mapValues { (_, doses) -> doses.sortedWith(compareBy<DayDose, LocalTime?>(nullsLast()) { it.time }.thenBy { it.medicationId }.thenBy { it.slotKey }) }
}

/** The counts of each day that has a dose to count. A dose still ahead, or an early one left alone, is in none of them. */
fun doseCounts(
    plans: List<MedicationPlan>,
    logs: List<DoseLog>,
    from: LocalDate,
    to: LocalDate,
    now: LocalDateTime,
): Map<LocalDate, PeriodCounts> = dayDoses(plans, logs, from, to, now).mapValues { (_, doses) ->
    PeriodCounts(
        taken = doses.count { it.standing == DoseStanding.TAKEN },
        skipped = doses.count { it.standing == DoseStanding.SKIPPED },
        notLogged = doses.count { it.standing == DoseStanding.NOT_LOGGED },
    )
}.filterValues { it.total > 0 }
