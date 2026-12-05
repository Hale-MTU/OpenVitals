package tech.mmarca.openvitals.domain.report

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.doseCounts
import tech.mmarca.openvitals.domain.model.ReportMedicationRow
import tech.mmarca.openvitals.domain.model.ReportMedicationSection

/**
 * The medications taken at some time from [from] to [to], by name, each with the doses of those
 * days that have come due by [now]. One that began after the range, or was over before it, is
 * left out; a deleted one always is. A medication is over once it is archived, or its last day
 * has passed; [zone] says which day an archive fell on.
 */
fun medicationReportSection(
    plans: List<MedicationPlan>,
    logs: List<DoseLog>,
    from: LocalDate,
    to: LocalDate,
    now: LocalDateTime,
    zone: ZoneId,
): ReportMedicationSection {
    val today = now.toLocalDate()
    val rows = plans.filterNot { it.medication.isDeleted }.sortedBy { it.medication.displayName.lowercase() }.mapNotNull { plan ->
        val medication = plan.medication
        val archivedOn = medication.archivedAt?.atZone(zone)?.toLocalDate()
        val lastDay = listOfNotNull(archivedOn, medication.endDate).minOrNull()
        if (medication.startDate.isAfter(to) || (lastDay != null && lastDay.isBefore(from))) return@mapNotNull null
        val over = archivedOn != null || (lastDay != null && lastDay.isBefore(today))
        val counts = doseCounts(listOf(plan), logs, from, to, now).values.fold(PeriodCounts(), PeriodCounts::plus)
        ReportMedicationRow(plan, lastDay.takeIf { over }, counts)
    }
    return ReportMedicationSection(inUse = rows.filter { it.lastDay == null }, ended = rows.filter { it.lastDay != null })
}
