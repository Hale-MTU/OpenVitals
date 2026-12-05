package tech.mmarca.openvitals.domain.medication

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * The minute a change to a schedule takes effect: the one after [now]. A dose due in the minute
 * of the edit stays with the schedule it came due under.
 */
fun scheduleCut(now: LocalDateTime): LocalDateTime = now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)

/**
 * The first schedule of a medication. Tracking starts when it is added: with a start today or
 * earlier nothing is due before the minute after [now], so a morning dose is not reported as
 * missed by the afternoon it was typed in. A start still ahead begins with that day.
 */
fun firstSchedule(
    startDate: LocalDate,
    rule: ScheduleRule,
    times: List<DoseTime>,
    now: LocalDateTime,
    asNeededQuantity: Double? = null,
): ScheduleVersion = ScheduleVersion(
    effectiveFrom = maxOf(startDate.atStartOfDay(), scheduleCut(now)),
    rule = rule,
    times = times.inOrder(),
    asNeededQuantity = asNeededQuantity,
)

/**
 * The plan with a new schedule from the minute after [now]. Earlier versions end there and are
 * otherwise untouched, so the past keeps the doses that were due. A version that had not begun
 * yet, such as one made a moment ago in the same minute, is replaced.
 */
fun MedicationPlan.withSchedule(
    rule: ScheduleRule,
    times: List<DoseTime>,
    now: LocalDateTime,
    editedAt: Instant,
    asNeededQuantity: Double? = null,
): MedicationPlan {
    val cut = maxOf(scheduleCut(now), medication.startDate.atStartOfDay())
    return copy(
        medication = medication.copy(updatedAt = editedAt),
        versions = versions.endedAt(cut) + ScheduleVersion(cut, rule, times.inOrder(), asNeededQuantity = asNeededQuantity),
    )
}

/** The plan with no schedule in force from the minute after [now]: nothing more comes due, and what was logged stays. */
fun MedicationPlan.archived(now: LocalDateTime, editedAt: Instant): MedicationPlan = copy(
    medication = medication.copy(archivedAt = editedAt, updatedAt = editedAt),
    versions = versions.endedAt(scheduleCut(now)),
)

/**
 * The plan taken up again with the schedule it last had, from the minute after [now]. The time it
 * was archived holds no doses, so none of them shows as not logged.
 */
fun MedicationPlan.unarchived(now: LocalDateTime, editedAt: Instant): MedicationPlan {
    val cut = scheduleCut(now)
    val ended = versions.endedAt(cut)
    val last = versions.maxByOrNull { it.effectiveFrom }
    return copy(
        medication = medication.copy(archivedAt = null, updatedAt = editedAt),
        versions = ended + listOfNotNull(last?.copy(effectiveFrom = cut, effectiveTo = null)),
    )
}

/** The versions that began before [cut], each ending there at the latest, oldest first. */
private fun List<ScheduleVersion>.endedAt(cut: LocalDateTime): List<ScheduleVersion> =
    filter { it.effectiveFrom.isBefore(cut) }
        .map { version -> if (version.effectiveTo == null || version.effectiveTo.isAfter(cut)) version.copy(effectiveTo = cut) else version }
        .sortedBy { it.effectiveFrom }

/** Times to the minute, earliest first. */
private fun List<DoseTime>.inOrder(): List<DoseTime> =
    map { it.copy(time = it.time.truncatedTo(ChronoUnit.MINUTES)) }.sortedBy { it.time }
