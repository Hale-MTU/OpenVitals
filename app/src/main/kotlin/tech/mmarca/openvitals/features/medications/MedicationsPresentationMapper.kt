package tech.mmarca.openvitals.features.medications

import java.time.LocalDate
import java.time.LocalDateTime
import tech.mmarca.healthcalculations.model.DatePeriod
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.domain.medication.DayDose
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.SupplyLeft
import tech.mmarca.openvitals.domain.medication.dayDoses
import tech.mmarca.openvitals.domain.medication.doseCounts
import tech.mmarca.openvitals.domain.medication.nextOccurrenceAfter

/** Turns the plans and the dose log into what the screen shows. Everything that decides is in `domain/medication`. */
internal object MedicationsPresentationMapper {

    fun build(
        plans: List<MedicationPlan>,
        logs: List<DoseLog>,
        period: DatePeriod,
        range: TimeRange,
        now: LocalDateTime,
        supplies: Map<String, SupplyLeft> = emptyMap(),
    ): MedicationsDisplayState {
        val known = plans.filterNot { it.medication.isDeleted }
        val byId = known.associateBy { it.medication.id }
        val rows = known.sortedBy { it.medication.displayName.lowercase() }.map { it.toListRow(now, supplies[it.medication.id]) to it.medication.isArchived }
        val lists = MedicationsDisplayState(
            medications = rows.filterNot { it.second }.map { it.first },
            archived = rows.filter { it.second }.map { it.first },
        )
        return if (range == TimeRange.DAY) {
            lists.withDay(known, byId, logs, period.start, now)
        } else {
            lists.withPeriod(known, logs, period, range, now)
        }
    }

    private fun MedicationsDisplayState.withDay(
        plans: List<MedicationPlan>,
        byId: Map<String, MedicationPlan>,
        logs: List<DoseLog>,
        date: LocalDate,
        now: LocalDateTime,
    ): MedicationsDisplayState {
        val doses = dayDoses(plans, logs, date, date, now)[date].orEmpty().mapNotNull { dose -> byId[dose.medicationId]?.let { doseRow(dose, it, date) } }
        val (scheduled, beside) = doses.partition { it.scheduled && it.time != null }
        val asNeeded = plans.filter { it.isAsNeeded && !it.medication.isArchived && it.medication.covers(date) }
            .sortedBy { it.medication.displayName.lowercase() }
        val asNeededIds = asNeeded.map { it.medication.id }.toSet()
        // A medication on a schedule is taken on a day it has none too, or twice: such a dose is logged beside it.
        val loggable = plans.filter { !it.isAsNeeded && !it.medication.isArchived && it.medication.covers(date) }
            .sortedBy { it.medication.displayName.lowercase() }
        // A dose of a medication taken as needed shows under it, not a second time among the others.
        val (ofAsNeeded, others) = beside.partition { it.medicationId in asNeededIds }
        val byMedication = ofAsNeeded.groupBy { it.medicationId }
        return copy(
            groups = scheduled.groupBy { it.time!! }.toSortedMap().map { (time, group) -> MedicationTimeGroup(time, group.sortedBy { it.name.lowercase() }) },
            beside = others,
            asNeeded = asNeeded.map { plan ->
                AsNeededRow(
                    medicationId = plan.medication.id,
                    name = plan.medication.displayName,
                    form = plan.medication.form,
                    strength = plan.medication.strength,
                    offeredQuantity = plan.current?.asNeededQuantity ?: 1.0,
                    doses = byMedication[plan.medication.id].orEmpty(),
                    color = plan.medication.color,
                    firstDay = plan.medication.startDate,
                    lastDay = plan.medication.endDate,
                )
            },
            loggable = loggable.map(::loggableRow),
            nextDose = scheduled.filter { it.standing == DoseStanding.UPCOMING }.mapNotNull { it.time }.minOrNull(),
            counts = doses.fold(PeriodCounts()) { counts, row -> counts + row.standing.asCounts() },
        )
    }

    private fun MedicationsDisplayState.withPeriod(
        plans: List<MedicationPlan>,
        logs: List<DoseLog>,
        period: DatePeriod,
        range: TimeRange,
        now: LocalDateTime,
    ): MedicationsDisplayState {
        val perDay = doseCounts(plans, logs, period.start, period.end, now)
        val perMedication = plans.mapNotNull { plan ->
            // Given one plan, the counts hold that medication's doses alone: a log of another is not its.
            val counts = doseCounts(listOf(plan), logs, period.start, period.end, now).values.fold(PeriodCounts(), PeriodCounts::plus)
            MedicationCountsRow(plan.medication.id, plan.medication.displayName, counts).takeIf { counts.total > 0 }
        }
        return copy(
            counts = perDay.values.fold(PeriodCounts(), PeriodCounts::plus),
            dayCounts = perDay.toSortedMap().map { (date, counts) -> DayCounts(date, counts) },
            bars = logsBars(perDay, period, range),
            byMedication = perMedication.sortedBy { it.name.lowercase() },
        )
    }

    /**
     * A bar for every day of a week or a month, and for every month of a year, whether or not a
     * dose counts there: an empty day is a gap in the chart, not a missing bar. The period read
     * ends today, so the days of this week, month or year still to come are added as empty ones,
     * and the bars keep their place as the days pass.
     */
    internal fun logsBars(perDay: Map<LocalDate, PeriodCounts>, period: DatePeriod, range: TimeRange): List<LogsBar> {
        val whole = when (range) {
            TimeRange.YEAR -> period.start.plusYears(1)
            TimeRange.MONTH -> period.start.plusMonths(1)
            else -> period.start.plusWeeks(1)
        }.minusDays(1)
        val end = maxOf(period.end, whole)
        val days = generateSequence(period.start) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }
        if (range != TimeRange.YEAR) return days.map { LogsBar(it, perDay[it] ?: PeriodCounts()) }.toList()
        return days.groupBy { it.withDayOfMonth(1) }.toSortedMap().map { (month, monthDays) ->
            LogsBar(month, monthDays.fold(PeriodCounts()) { counts, day -> counts + (perDay[day] ?: PeriodCounts()) })
        }
    }

    private fun MedicationPlan.toListRow(now: LocalDateTime, supply: SupplyLeft?): MedicationListRow {
        val version = current
        return MedicationListRow(
            id = medication.id,
            name = medication.displayName,
            form = medication.form,
            strength = medication.strength,
            color = medication.color,
            schedule = ScheduleSummary(version?.rule, version?.times.orEmpty()),
            nextDose = nextOccurrenceAfter(now)?.slot,
            supply = supply,
        )
    }

    /** A medication on a schedule, for a dose logged beside it: offered with the amount of the schedule's first dose. */
    fun loggableRow(plan: MedicationPlan): AsNeededRow = AsNeededRow(
        medicationId = plan.medication.id,
        name = plan.medication.displayName,
        form = plan.medication.form,
        strength = plan.medication.strength,
        offeredQuantity = plan.current?.times?.firstOrNull()?.quantity ?: 1.0,
        color = plan.medication.color,
        firstDay = plan.medication.startDate,
        lastDay = plan.medication.endDate,
    )

    /** A dose of [plan] on [date], as a screen shows it. */
    fun doseRow(dose: DayDose, plan: MedicationPlan, date: LocalDate): MedicationDoseRow = with(dose) { MedicationDoseRow(
        medicationId = medicationId,
        slotKey = slotKey,
        date = log?.date ?: slot?.date ?: date,
        name = plan.medication.displayName,
        form = plan.medication.form,
        strength = plan.medication.strength,
        time = time,
        quantity = quantity,
        standing = standing,
        scheduled = scheduled,
        takenTime = log?.takeIf { it.status == DoseStatus.TAKEN }?.takenTime,
        color = plan.medication.color,
    ) }

    private fun DoseStanding.asCounts(): PeriodCounts = when (this) {
        DoseStanding.TAKEN -> PeriodCounts(taken = 1)
        DoseStanding.SKIPPED -> PeriodCounts(skipped = 1)
        DoseStanding.NOT_LOGGED -> PeriodCounts(notLogged = 1)
        DoseStanding.UPCOMING, DoseStanding.EARLY -> PeriodCounts()
    }
}
