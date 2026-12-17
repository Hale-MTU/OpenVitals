package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import java.time.LocalDate
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.data.repository.MedicineRegistersState
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.ui.components.DetailRow
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.EmptyState
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.OpenVitalsFilledButton
import tech.mmarca.openvitals.ui.components.OpenVitalsListRow
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.ReminderLinkRow
import tech.mmarca.openvitals.ui.components.SectionHeader
import tech.mmarca.openvitals.ui.components.chartSemanticSummary
import tech.mmarca.openvitals.ui.components.foldToggle
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/** A section card's place on the screen: the screen's gutter at the sides, a little air between cards. */
private val SectionCard = Modifier.fillMaxWidth().padding(horizontal = LayoutMetrics.screenGutter, vertical = Spacing.xs)

/** What the medications screen does when something on it is tapped. */
internal data class MedicationsScreenActions(
    val dose: DoseRowActions,
    val onTakeAll: (MedicationTimeGroup) -> Unit,
    val onLogAsNeeded: (AsNeededRow) -> Unit,
    val onLogAsNeededOther: (AsNeededRow) -> Unit,
    val onAddMedication: () -> Unit,
    val onOpenMedication: (String) -> Unit,
    val onOpenReminders: () -> Unit,
    val onDismissNotice: () -> Unit,
    val onToggleArchived: () -> Unit,
    val onImportRegister: (String) -> Unit,
    val onRemoveRegister: (String) -> Unit,
)

/**
 * A day's doses, to be logged, or a longer period's counts, then the medications. The day comes
 * first: it is what the screen is opened for. What is set once (the reminders, the list as a PDF)
 * is a line or an action away, not a card above the doses.
 */
internal fun LazyListScope.medicationsContent(
    state: MedicationsUiState,
    formatters: DateTimeFormatterProvider,
    actions: MedicationsScreenActions,
    canNotify: Boolean,
    archivedOpen: Boolean,
    registers: MedicineRegistersState,
) {
    val display = state.display
    val gutter = Modifier.padding(horizontal = LayoutMetrics.screenGutter)
    if (!state.betaNoticeSeen) {
        item(key = "notice") { MedicationNoticeCard(onDismiss = actions.onDismissNotice, modifier = gutter) }
    }
    if (!display.hasMedications) {
        // Until the first read lands nothing is known: the empty state would only flash.
        if (state.isLoading) return
        item(key = "empty") {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = SectionCard) {
                EmptyState(
                    message = stringResource(R.string.medications_empty_title),
                    icon = Icons.Outlined.Medication,
                    detail = stringResource(R.string.medications_empty_body),
                )
                OpenVitalsFilledButton(onClick = actions.onAddMedication) { Text(stringResource(R.string.medications_add)) }
            }
        }
        // Names are for adding a medication, so the registers show before there is one.
        item(key = "registers") { MedicineRegistersCard(registers, actions.onImportRegister, actions.onRemoveRegister) }
        return
    }
    if (state.selectedRange == TimeRange.DAY) {
        dayContent(state, formatters, actions, canNotify)
    } else {
        periodContent(display, state.selectedRange, formatters)
    }
    medicationList(display.medications, formatters, actions.onOpenMedication)
    item(key = "add") {
        OpenVitalsListRow(
            title = stringResource(R.string.medications_add),
            icon = Icons.Outlined.Add,
            iconTint = MaterialTheme.colorScheme.primary,
            onClick = actions.onAddMedication,
            modifier = gutter,
        )
    }
    if (display.archived.isNotEmpty()) {
        item(key = "archived-header") { ArchivedHeader(display.archived.size, archivedOpen, actions.onToggleArchived) }
        if (archivedOpen) medicationList(display.archived, formatters, actions.onOpenMedication, header = false)
    }
    item(key = "registers") { MedicineRegistersCard(registers, actions.onImportRegister, actions.onRemoveRegister) }
}

private fun LazyListScope.dayContent(
    state: MedicationsUiState,
    formatters: DateTimeFormatterProvider,
    actions: MedicationsScreenActions,
    canNotify: Boolean,
) {
    val display = state.display
    val gutter = Modifier.padding(horizontal = LayoutMetrics.screenGutter)
    item(key = "summary") { DaySummary(display, formatters, modifier = gutter) }
    item(key = "reminders") {
        val problem = when {
            !state.remindersEnabled -> null
            !canNotify -> stringResource(R.string.reminders_permission_missing)
            state.lateReminders > 0 -> pluralStringResource(R.plurals.medications_reminders_late, state.lateReminders, state.lateReminders)
            else -> null
        }
        ReminderLinkRow(enabled = state.remindersEnabled, onOpen = actions.onOpenReminders, problem = problem, modifier = gutter)
    }
    val nothingAtAll = display.groups.isEmpty() && display.beside.isEmpty() && display.asNeeded.isEmpty()
    if (display.groups.isNotEmpty() || nothingAtAll) {
        item(key = "doses") {
            DetailSectionCard(title = stringResource(R.string.medications_doses_title), modifier = SectionCard) {
                if (display.groups.isEmpty()) {
                    Text(
                        text = stringResource(R.string.medications_nothing_due),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                display.groups.forEachIndexed { index, group ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    TimeHeader(group, formatters, onTakeAll = { actions.onTakeAll(group) })
                    group.doses.forEach { dose -> MedicationDoseLine(dose, formatters, actions.dose) }
                }
            }
        }
    }
    if (display.asNeeded.isNotEmpty()) {
        item(key = "as-needed") {
            DetailSectionCard(title = stringResource(R.string.medical_timing_as_needed), modifier = SectionCard) {
                display.asNeeded.forEach { row -> AsNeededItem(row, formatters, actions) }
            }
        }
    }
    if (display.beside.isNotEmpty()) {
        item(key = "beside") {
            DetailSectionCard(title = stringResource(R.string.medications_also_logged), modifier = SectionCard) {
                display.beside.forEach { dose -> MedicationDoseLine(dose, formatters, actions.dose) }
            }
        }
    }
}

/** The day's counts on one line, and when the next dose is. Nothing when the day has neither. */
@Composable
private fun DaySummary(display: MedicationsDisplayState, formatters: DateTimeFormatterProvider, modifier: Modifier = Modifier) {
    val parts = listOfNotNull(
        countsLine(display.counts).takeIf { it.isNotEmpty() },
        display.nextDose?.let { stringResource(R.string.medications_next_dose) + ": " + formatters.shortTime().format(it) },
    )
    if (parts.isEmpty()) return
    Text(
        text = parts.joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(vertical = Spacing.xs),
    )
}

/** The time a group of doses is due, and "Log all as taken" where that saves a tap. */
@Composable
private fun TimeHeader(group: MedicationTimeGroup, formatters: DateTimeFormatterProvider, onTakeAll: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = formatters.shortTime().format(group.time),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (group.canLogAll) {
            OpenVitalsTextButton(onClick = onTakeAll) { Text(stringResource(R.string.medications_log_all)) }
        }
    }
}

/** A medication taken as needed: a button that logs a dose now, and each dose of the day under it. */
@Composable
private fun AsNeededItem(row: AsNeededRow, formatters: DateTimeFormatterProvider, actions: MedicationsScreenActions) {
    val locale = LocalConfiguration.current.locales[0]
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Icon(imageVector = row.form.icon, contentDescription = null, tint = medicationTint(row.color))
            Text(
                text = listOfNotNull(row.name, row.strength?.let { strengthText(it, locale) }).joinToString(" · "),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            OpenVitalsOutlinedButton(onClick = { actions.onLogAsNeeded(row) }) {
                Text(stringResource(R.string.medications_log_dose) + " · " + doseCountText(row.offeredQuantity, locale))
            }
        }
        OpenVitalsTextButton(onClick = { actions.onLogAsNeededOther(row) }) { Text(stringResource(R.string.medications_log_other)) }
        row.doses.forEach { dose ->
            MedicationDoseLine(dose, formatters, actions.dose, label = dose.takenTime?.let { formatters.shortTime().format(it) } ?: dose.name)
        }
    }
}

private fun LazyListScope.periodContent(display: MedicationsDisplayState, range: TimeRange, formatters: DateTimeFormatterProvider) {
    item(key = "counts") {
        val title = stringResource(R.string.medications_doses_title)
        DetailSectionCard(title = title, modifier = SectionCard) {
            if (display.counts.total > 0) {
                MedicationLogsChart(display.bars, range, chartSemanticSummary(title = title, summaryText = countsLine(display.counts)))
            }
            CountRows(display.counts)
        }
    }
    if (display.byMedication.isNotEmpty()) {
        item(key = "by-medication") {
            DetailSectionCard(title = stringResource(R.string.medications_by_medication), modifier = SectionCard) {
                display.byMedication.forEach { row -> DetailRow(label = row.name, value = countsLine(row.counts)) }
            }
        }
    }
    if (display.dayCounts.isNotEmpty()) {
        item(key = "by-day") {
            DetailSectionCard(title = stringResource(R.string.medications_by_day), modifier = SectionCard) {
                // Newest first: the days a person looks for are the last ones.
                display.dayCounts.asReversed().forEach { day ->
                    DetailRow(label = formatters.mediumDate().format(day.date), value = countsLine(day.counts))
                }
            }
        }
    }
}

private fun LazyListScope.medicationList(
    rows: List<MedicationListRow>,
    formatters: DateTimeFormatterProvider,
    onOpenMedication: (String) -> Unit,
    header: Boolean = true,
) {
    if (rows.isEmpty()) return
    if (header) item(key = "list-title") { SectionHeader(text = stringResource(R.string.medications_your_list)) }
    items(rows, key = { "medication-${it.id}" }) { row -> MedicationListItem(row, formatters, onOpenMedication) }
}

/** A medication in the list: what it is, how it is taken, its next dose, and what is left of it, in red when that is little. */
@Composable
private fun MedicationListItem(row: MedicationListRow, formatters: DateTimeFormatterProvider, onOpenMedication: (String) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val resources = LocalResources.current
    val next = row.nextDose?.let { slot ->
        val today = LocalDate.now()
        val time = formatters.shortTime().format(slot.time)
        val at = when (slot.date) {
            today -> time
            today.plusDays(1) -> stringResource(R.string.medications_next_tomorrow, time)
            else -> formatters.mediumDateTime().format(slot.at)
        }
        stringResource(R.string.medications_next_dose) + ": " + at
    }
    OpenVitalsListRow(
        title = listOfNotNull(row.name, row.strength?.let { strengthText(it, locale) }).joinToString(" · "),
        icon = row.form.icon,
        iconTint = medicationColor(row.color) ?: MaterialTheme.colorScheme.onSurface,
        supporting = listOfNotNull(scheduleText(row.schedule, formatters), next).joinToString(" · ").takeIf { it.isNotEmpty() },
        note = row.supply?.let { supplyWords(resources, it) },
        noteColor = if (row.supply?.isLow == true) MaterialTheme.colorScheme.error else null,
        onClick = { onOpenMedication(row.id) },
        modifier = Modifier.padding(horizontal = LayoutMetrics.screenGutter, vertical = Spacing.xs),
    )
}

@Composable
private fun ArchivedHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .foldToggle(open) { onToggle() }
            .padding(horizontal = LayoutMetrics.screenGutter, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.medications_archived) + " (" + count + ")",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        Icon(imageVector = if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
    }
}

/**
 * Said once, the first time the screen opens: the feature is new, gives no medical advice, and
 * Android can delay or drop a reminder. On the screen, not over it, and gone once read.
 */
@Composable
private fun MedicationNoticeCard(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(LayoutMetrics.cardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(text = stringResource(R.string.medications_beta_body), style = MaterialTheme.typography.bodyMedium)
            OpenVitalsTextButton(onClick = onDismiss) { Text(stringResource(R.string.medical_beta_notice_accept)) }
        }
    }
}

/** The three counts, each on its own row. Counts only: no share of doses taken is shown. */
@Composable
internal fun CountRows(counts: PeriodCounts) {
    DetailRow(label = stringResource(R.string.medications_taken), value = counts.taken.toString())
    DetailRow(label = stringResource(R.string.medications_skipped), value = counts.skipped.toString())
    DetailRow(label = stringResource(R.string.medications_not_logged), value = counts.notLogged.toString())
}

/** The counts that are not zero, on one line. */
@Composable
private fun countsLine(counts: PeriodCounts): String = listOfNotNull(
    counts.taken.takeIf { it > 0 }?.let { stringResource(R.string.medications_taken) + ": " + it },
    counts.skipped.takeIf { it > 0 }?.let { stringResource(R.string.medications_skipped) + ": " + it },
    counts.notLogged.takeIf { it > 0 }?.let { stringResource(R.string.medications_not_logged) + ": " + it },
).joinToString(" · ")
