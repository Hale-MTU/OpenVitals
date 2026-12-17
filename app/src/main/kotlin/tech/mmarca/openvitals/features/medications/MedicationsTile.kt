package tech.mmarca.openvitals.features.medications

import androidx.compose.runtime.Immutable
import java.time.LocalDateTime
import java.time.LocalTime
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.dayDoses
import tech.mmarca.openvitals.domain.medication.nextOccurrenceAfter

/**
 * What the dashboard's medications tile says: how today's doses stand, and the next one nothing
 * has been said of. It is about now, whichever day the dashboard shows.
 */
@Immutable
data class MedicationsTileDisplay(
    /** Today's doses that were taken, skipped, or came due without a word. */
    val today: PeriodCounts,
    /** When the next dose still open is due, or null when none is ahead. */
    val nextDose: LocalDateTime? = null,
    /** Whether [nextDose] is today or tomorrow, when its time alone says enough. */
    val nextDoseSoon: Boolean = true,
    /** Whether [nextDose] is tomorrow's, which the tile says beside its time. */
    val nextDoseTomorrow: Boolean = false,
    /** Today's doses in the order of the day, for a tile with room to list them. */
    val doses: List<MedicationsTileDose> = emptyList(),
) {
    /** A dose came due and nothing was said of it: the tile leads with that. */
    val hasUnlogged: Boolean get() = today.notLogged > 0

    /**
     * The tile's one figure: the doses not logged while there are any, else when the next one is
     * due, else how many were taken today.
     */
    fun headline(formatters: DateTimeFormatterProvider): String = when {
        hasUnlogged -> today.notLogged.toString()
        nextDose != null -> if (nextDoseSoon) formatters.shortTime().format(nextDose) else formatters.chartDay().format(nextDose)
        else -> today.taken.toString()
    }
}

/** One of today's doses on the tile: when, which medication, and how it stands. Names show only inside the app. */
@Immutable
data class MedicationsTileDose(val time: LocalTime, val name: String, val standing: DoseStanding) {
    val isOpen: Boolean get() = standing == DoseStanding.NOT_LOGGED || standing == DoseStanding.UPCOMING || standing == DoseStanding.EARLY
}

/**
 * The tile for [plans] and the [logs] of today and tomorrow, or null when no medication is in
 * use: one that is deleted or archived asks for nothing, and a dashboard without medications
 * has no tile for them.
 */
internal fun medicationsTile(plans: List<MedicationPlan>, logs: List<DoseLog>, now: LocalDateTime): MedicationsTileDisplay? {
    val inUse = plans.filterNot { it.medication.isDeleted || it.medication.isArchived }
    if (inUse.isEmpty()) return null
    val today = now.toLocalDate()
    val tomorrow = today.plusDays(1)
    val doses = dayDoses(inUse, logs, today, tomorrow, now)
    val counts = doses[today].orEmpty().fold(PeriodCounts()) { counts, dose ->
        when (dose.standing) {
            DoseStanding.TAKEN -> counts.copy(taken = counts.taken + 1)
            DoseStanding.SKIPPED -> counts.copy(skipped = counts.skipped + 1)
            DoseStanding.NOT_LOGGED -> counts.copy(notLogged = counts.notLogged + 1)
            DoseStanding.UPCOMING, DoseStanding.EARLY -> counts
        }
    }
    // A dose of tonight taken early is no longer the next one. Past tomorrow nothing is logged yet, so the schedule alone says.
    val soon = doses.values.flatten().filter { it.standing == DoseStanding.UPCOMING }.mapNotNull { it.slot?.at }.minOrNull()
    val later = soon ?: inUse.mapNotNull { it.nextOccurrenceAfter(tomorrow.plusDays(1).atStartOfDay().minusNanos(1))?.slot?.at }.minOrNull()
    val names = inUse.associate { it.medication.id to it.medication.displayName }
    val listed = doses[today].orEmpty().filter { it.scheduled }.mapNotNull { dose ->
        val time = dose.time ?: return@mapNotNull null
        MedicationsTileDose(time, names[dose.medicationId] ?: return@mapNotNull null, dose.standing)
    }.sortedWith(compareBy({ it.time }, { it.name.lowercase() }))
    return MedicationsTileDisplay(
        today = counts,
        nextDose = later,
        nextDoseSoon = soon != null,
        nextDoseTomorrow = later?.toLocalDate() == tomorrow,
        doses = listed,
    )
}

/** Reads the tile as it stands at [now]. */
internal suspend fun MedicationRepository.dashboardTile(now: LocalDateTime): MedicationsTileDisplay? {
    val today = now.toLocalDate()
    return medicationsTile(plans(), doses(today, today.plusDays(1)), now)
}
