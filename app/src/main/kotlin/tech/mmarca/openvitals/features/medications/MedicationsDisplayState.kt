package tech.mmarca.openvitals.features.medications

import androidx.compose.runtime.Immutable
import java.time.LocalDate
import java.time.LocalTime
import tech.mmarca.openvitals.domain.medication.DoseSlot
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.DoseTime
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationStrength
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.SupplyLeft

/** A schedule for the screen to put into words. [rule] is null for a medication with none in force. */
@Immutable
data class ScheduleSummary(val rule: ScheduleRule?, val times: List<DoseTime> = emptyList())

/**
 * One dose of the day. [date] is the day it counts on, which a log of it must carry. [time] is
 * when it was due, or for a dose beside the schedule, when it was taken.
 */
@Immutable
data class MedicationDoseRow(
    val medicationId: String,
    val slotKey: String,
    val date: LocalDate,
    val name: String,
    val form: MedicationForm,
    val strength: MedicationStrength?,
    val time: LocalTime?,
    val quantity: Double?,
    val standing: DoseStanding,
    val scheduled: Boolean,
    /** The time on the clock when it was taken, for a dose that was. */
    val takenTime: LocalTime? = null,
    val color: String? = null,
) {
    /** Nothing has been said of it yet. */
    val isOpen: Boolean
        get() = standing == DoseStanding.NOT_LOGGED || standing == DoseStanding.UPCOMING || standing == DoseStanding.EARLY
}

/** The doses due at one time of the day. */
@Immutable
data class MedicationTimeGroup(val time: LocalTime, val doses: List<MedicationDoseRow>) {
    /** "Log all as taken" is worth offering when it saves a tap. */
    val canLogAll: Boolean get() = doses.count { it.isOpen } > 1
}

/**
 * A medication taken when needed, on the day shown: the doses of it logged there, and the amount a new one is offered with.
 * The same row carries a medication on a schedule to a dose logged beside it ([MedicationsDisplayState.loggable]): its
 * doses are then the schedule's, and the amount offered is the schedule's first.
 */
@Immutable
data class AsNeededRow(
    val medicationId: String,
    val name: String,
    val form: MedicationForm,
    val strength: MedicationStrength?,
    val offeredQuantity: Double,
    val doses: List<MedicationDoseRow> = emptyList(),
    val color: String? = null,
    /** The medication's first and last day: a dose logged beside the schedule is on one of them. */
    val firstDay: LocalDate? = null,
    val lastDay: LocalDate? = null,
) {
    val takenCount: Int get() = doses.count { it.standing == DoseStanding.TAKEN }
}

/** A medication in the list. [nextDose] is null when nothing more is due, and [supply] when nobody counts what is left. */
@Immutable
data class MedicationListRow(
    val id: String,
    val name: String,
    val form: MedicationForm,
    val strength: MedicationStrength?,
    val color: String?,
    val schedule: ScheduleSummary,
    val nextDose: DoseSlot?,
    val supply: SupplyLeft? = null,
)

@Immutable
data class MedicationCountsRow(val id: String, val name: String, val counts: PeriodCounts)

@Immutable
data class DayCounts(val date: LocalDate, val counts: PeriodCounts)

/** One bar of the logs chart: a day of a week or a month, or a month of a year, from [start]. */
@Immutable
data class LogsBar(val start: LocalDate, val counts: PeriodCounts)

/**
 * What the medications screen shows. A day has [groups], [asNeeded] with the doses logged of
 * each, [beside] (other doses logged that the schedule did not ask for), [loggable] (the
 * medications on a schedule that a dose beside it can be logged for) and [nextDose], the time
 * of the first dose still ahead. A longer period has [counts], [dayCounts], [bars] and
 * [byMedication]. The lists of medications show in both.
 */
@Immutable
data class MedicationsDisplayState(
    val groups: List<MedicationTimeGroup> = emptyList(),
    val beside: List<MedicationDoseRow> = emptyList(),
    val asNeeded: List<AsNeededRow> = emptyList(),
    val loggable: List<AsNeededRow> = emptyList(),
    val nextDose: LocalTime? = null,
    val counts: PeriodCounts = PeriodCounts(),
    val dayCounts: List<DayCounts> = emptyList(),
    val bars: List<LogsBar> = emptyList(),
    val byMedication: List<MedicationCountsRow> = emptyList(),
    val medications: List<MedicationListRow> = emptyList(),
    val archived: List<MedicationListRow> = emptyList(),
) {
    val hasMedications: Boolean get() = medications.isNotEmpty() || archived.isNotEmpty()
}
