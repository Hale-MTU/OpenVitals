package tech.mmarca.openvitals.features.reports.pdf

import java.time.LocalDate
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.model.ReportMedicationRow
import tech.mmarca.openvitals.domain.model.ReportMedicationSection

/** The medications section's strings and the words for a plan, resolved before the writer runs. */
data class ReportPdfMedicationLabels(
    val title: String,
    val scope: String,
    val none: String,
    val inUse: String,
    val ended: String,
    val schedule: String,
    val until: String,
    val taken: String,
    val skipped: String,
    val notLogged: String,
    /** The name the user knows it by, with its strength. */
    val name: (MedicationPlan) -> String,
    /** How it is taken, in words. */
    val scheduleWords: (MedicationPlan) -> String,
    val date: (LocalDate) -> String,
)

private val Columns = listOf(0.32f, 0.32f, 0.12f, 0.11f, 0.13f)
private const val LastRowGap = 12f
private const val EmptyCell = "–"

/**
 * The medications section: what it covers, then the medications in use with how each is taken,
 * then those that ended, with their last day. Every row has the doses of the range as they were
 * logged. [notice] builds a wrapping line.
 */
internal fun medicationItems(
    section: ReportMedicationSection,
    labels: ReportPdfMedicationLabels,
    titleItem: LayoutItem,
    notice: (String) -> LayoutItem,
    headerHeight: Float,
    rowHeight: Float,
): List<LayoutItem> {
    val items = mutableListOf(titleItem, notice(labels.scope))
    if (section.isEmpty) {
        items += LayoutItem(ReportBlock.StatusLine(labels.none), height = rowHeight + LastRowGap)
        return items
    }
    fun rows(rows: List<ReportMedicationRow>, second: (ReportMedicationRow) -> String) = rows.map { row ->
        listOf(labels.name(row.plan), second(row).ifBlank { EmptyCell }, row.counts.taken.toString(), row.counts.skipped.toString(), row.counts.notLogged.toString())
    }
    val counts = listOf(labels.taken, labels.skipped, labels.notLogged)
    items += table(
        header = listOf(labels.inUse, labels.schedule) + counts,
        columns = Columns,
        rows = rows(section.inUse) { labels.scheduleWords(it.plan) },
        headerHeight = headerHeight,
        rowHeight = rowHeight,
    )
    items += table(
        header = listOf(labels.ended, labels.until) + counts,
        columns = Columns,
        rows = rows(section.ended) { row -> row.lastDay?.let(labels.date).orEmpty() },
        headerHeight = headerHeight,
        rowHeight = rowHeight,
    )
    return items
}
