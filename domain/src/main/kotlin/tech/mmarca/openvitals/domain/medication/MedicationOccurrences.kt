package tech.mmarca.openvitals.domain.medication

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * When a scheduled dose is due: a day and a time on the phone's clock, with no zone. It is the
 * dose's identity, so a notification, the screen and another phone all name the same dose by it.
 */
data class DoseSlot(val date: LocalDate, val time: LocalTime) : Comparable<DoseSlot> {
    val at: LocalDateTime get() = LocalDateTime.of(date, time)

    /** `2026-12-03T08:00`. Keys sort as text in the order the doses are due. */
    val key: String get() = "${date}T${time.format(KeyTime)}"

    /**
     * The instant the dose is due in [zone]. A time a clock change skips is due as much later as
     * the clock jumped; a time the clock passes twice is due the first time.
     */
    fun dueAt(zone: ZoneId): Instant = ZonedDateTime.ofLocal(at, zone, null).toInstant()

    override fun compareTo(other: DoseSlot): Int = at.compareTo(other.at)

    companion object {
        /** What the key of a dose that was not scheduled starts with: one taken as needed, or beside the schedule. */
        const val UnscheduledPrefix = "x-"

        private val KeyTime = DateTimeFormatter.ofPattern("HH:mm")

        /** The slot [key] names. Null for the key of an unscheduled dose, or for anything else. */
        fun parse(key: String): DoseSlot? = runCatching { LocalDateTime.parse(key) }.getOrNull()
            ?.takeIf { it.second == 0 && it.nano == 0 }
            ?.let { DoseSlot(it.toLocalDate(), it.toLocalTime()) }

        fun unscheduledKey(id: String): String = UnscheduledPrefix + id
    }
}

/** A dose the schedule makes due. */
data class DoseOccurrence(val medicationId: String, val slot: DoseSlot, val quantity: Double)

/**
 * The doses due from [from] to [to], both days included, in the order they are due. A dose
 * exists when its day is one the medication is taken on, the schedule version that holds its
 * moment says that day, and that version has its time. A deleted medication has none.
 */
fun MedicationPlan.occurrences(from: LocalDate, to: LocalDate): List<DoseOccurrence> {
    if (medication.isDeleted) return emptyList()
    val first = maxOf(from, medication.startDate)
    val last = medication.endDate?.let { minOf(to, it) } ?: to
    if (last.isBefore(first)) return emptyList()
    val due = mutableListOf<DoseOccurrence>()
    versions.forEach { version ->
        if (version.times.isEmpty()) return@forEach
        var date = maxOf(first, version.effectiveFrom.toLocalDate())
        val end = version.effectiveTo?.toLocalDate()?.let { minOf(last, it) } ?: last
        while (!date.isAfter(end)) {
            if (version.rule.matches(date)) {
                version.times.forEach { dose ->
                    val slot = DoseSlot(date, dose.time)
                    if (version.contains(slot.at)) due += DoseOccurrence(medication.id, slot, dose.quantity)
                }
            }
            date = date.plusDays(1)
        }
    }
    // Versions never overlap. Should a stored set ever do, a dose is still due once.
    return due.distinctBy { it.slot }.sortedBy { it.slot }
}

/**
 * The doses due from [from] to [to] that came before tracking began: those of the first schedule
 * on the day it starts, at a time earlier than the minute it starts. A medication added in the
 * afternoon has its morning dose here. They can be logged, but nothing reminds of them, and one
 * left alone is not a miss. A start on a day ahead begins at midnight, so it has none.
 */
fun MedicationPlan.earlyOccurrences(from: LocalDate, to: LocalDate): List<DoseOccurrence> {
    if (medication.isDeleted) return emptyList()
    val first = versions.minByOrNull { it.effectiveFrom } ?: return emptyList()
    val day = first.effectiveFrom.toLocalDate()
    val inRange = !day.isBefore(from) && !day.isAfter(to)
    val inCourse = !day.isBefore(medication.startDate) && medication.endDate?.let { !day.isAfter(it) } != false
    if (!inRange || !inCourse || !first.rule.matches(day)) return emptyList()
    return first.times.map { DoseOccurrence(medication.id, DoseSlot(day, it.time), it.quantity) }
        .filter { it.slot.at.isBefore(first.effectiveFrom) }
}

/**
 * The first dose due after [after], or null when none ever is: an as-needed medication, an
 * archived one, a course that ended. The search starts at the day of [after] and at each later
 * day a schedule or its count begins, and looks one full cycle ahead of each.
 */
fun MedicationPlan.nextOccurrenceAfter(after: LocalDateTime): DoseOccurrence? {
    val today = after.toLocalDate()
    val starts = versions.flatMap { version ->
        listOfNotNull(
            version.effectiveFrom.toLocalDate(),
            (version.rule as? ScheduleRule.EveryNDays)?.anchor,
            (version.rule as? ScheduleRule.Cyclic)?.anchor,
        )
    } + medication.startDate + today
    return starts.filter { !it.isBefore(today) }.distinct().sorted().firstNotNullOfOrNull { start ->
        occurrences(start, start.plusDays(LongestCycleDays)).firstOrNull { it.slot.at.isAfter(after) }
    }
}

/** The longest stretch a rule can go without a dose day: a cycle of the most days on and the most off. */
private val LongestCycleDays: Long = 2L * ScheduleRule.CycleDaysRange.last
