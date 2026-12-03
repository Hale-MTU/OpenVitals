package tech.mmarca.openvitals.features.medications

import java.time.LocalDate
import java.time.LocalDateTime
import tech.mmarca.healthcalculations.model.DatePeriod
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.domain.medication.DayDose
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.PeriodCounts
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
    ): MedicationsDisplayState {
        val known = plans.filterNot { it.medication.isDeleted }
        val byId = known.associateBy { it.medication.id }
        val rows = known.sortedBy { it.medication.displayName.lowercase() }.map { it.toListRow(now) to it.medication.isArchived }
        val lists = MedicationsDisplayState(
            medications = rows.filterNot { it.second }.map { it.first },
            archived = rows.filter { it.second }.map { it.first },
        )
        return if (range == TimeRange.DAY) {
            lists.withDay(known, byId, logs, period.start, now)
        } else {
            lists.withPeriod(known, logs, period, now)
        }
    }

    private fun MedicationsDisplayState.withDay(
        plans: List<MedicationPlan>,
        byId: Map<String, MedicationPlan>,
        logs: List<DoseLog>,
        date: LocalDate,
        now: LocalDateTime,
    ): MedicationsDisplayState {
        val doses = dayDoses(plans, logs, date, date, now)[date].orEmpty().mapNotNull { dose -> byId[dose.medicationId]?.let { dose.toRow(it, date) } }
        val (scheduled, beside) = doses.partition { it.scheduled && it.time != null }
        val takenBeside = beside.filter { it.standing == DoseStanding.TAKEN }.groupingBy { it.medicationId }.eachCount()
        return copy(
            groups = scheduled.groupBy { it.time!! }.toSortedMap().map { (time, group) -> MedicationTimeGroup(time, group.sortedBy { it.name.lowercase() }) },
            beside = beside,
            asNeeded = plans.filter { it.isAsNeeded && !it.medication.isArchived && it.medication.covers(date) }
                .sortedBy { it.medication.displayName.lowercase() }
                .map { plan ->
                    AsNeededRow(
                        medicationId = plan.medication.id,
                        name = plan.medication.displayName,
                        form = plan.medication.form,
                        strength = plan.medication.strength,
                        offeredQuantity = plan.current?.asNeededQuantity ?: 1.0,
                        takenCount = takenBeside[plan.medication.id] ?: 0,
                    )
                },
            counts = doses.fold(PeriodCounts()) { counts, row -> counts + row.standing.asCounts() },
        )
    }

    private fun MedicationsDisplayState.withPeriod(
        plans: List<MedicationPlan>,
        logs: List<DoseLog>,
        period: DatePeriod,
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
            byMedication = perMedication.sortedBy { it.name.lowercase() },
        )
    }

    private fun MedicationPlan.toListRow(now: LocalDateTime): MedicationListRow {
        val version = current
        return MedicationListRow(
            id = medication.id,
            name = medication.displayName,
            form = medication.form,
            strength = medication.strength,
            color = medication.color,
            schedule = ScheduleSummary(version?.rule, version?.times.orEmpty()),
            nextDose = nextOccurrenceAfter(now)?.slot,
        )
    }

    private fun DayDose.toRow(plan: MedicationPlan, date: LocalDate): MedicationDoseRow = MedicationDoseRow(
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
    )

    private fun DoseStanding.asCounts(): PeriodCounts = when (this) {
        DoseStanding.TAKEN -> PeriodCounts(taken = 1)
        DoseStanding.SKIPPED -> PeriodCounts(skipped = 1)
        DoseStanding.NOT_LOGGED -> PeriodCounts(notLogged = 1)
        DoseStanding.UPCOMING -> PeriodCounts()
    }
}
