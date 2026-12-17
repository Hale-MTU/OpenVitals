package tech.mmarca.openvitals.features.medications

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.data.repository.MedicineRegistersState
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.ui.components.DetailRow
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.EmptyState
import tech.mmarca.openvitals.ui.components.OpenVitalsFilledButton
import tech.mmarca.openvitals.ui.components.OpenVitalsListRow
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.ReminderLinkRow
import tech.mmarca.openvitals.ui.components.SectionHeader
import tech.mmarca.openvitals.ui.components.chartSemanticSummary
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/** A day's doses, or a longer period's counts, and under either the medications themselves. */
internal fun LazyListScope.medicationsContent(
    state: MedicationsUiState,
    formatters: DateTimeFormatterProvider,
    onTake: (MedicationDoseRow) -> Unit,
    onSkip: (MedicationDoseRow) -> Unit,
    onUndo: (MedicationDoseRow) -> Unit,
    onTakeAll: (MedicationTimeGroup) -> Unit,
    onLogAsNeeded: (AsNeededRow) -> Unit,
    onLogOther: (DoseEntryTarget) -> Unit,
    onOpenMedication: (String) -> Unit,
    onExportList: () -> Unit,
    registers: MedicineRegistersState,
    onImportRegister: (String) -> Unit,
    onRemoveRegister: (String) -> Unit,
    canNotify: Boolean,
    onOpenReminders: () -> Unit,
) {
    val display = state.display
    if (!display.hasMedications) {
        item(key = "empty") {
            EmptyState(
                message = stringResource(R.string.medications_empty_title),
                icon = Icons.Outlined.Medication,
                detail = stringResource(R.string.medications_empty_body),
            )
        }
        // Names are for adding a medication, so the registers show before there is one.
        item(key = "registers") { MedicineRegistersCard(registers, onImportRegister, onRemoveRegister) }
        return
    }
    item(key = "reminders") {
        val problem = when {
            !state.remindersEnabled -> null
            !canNotify -> stringResource(R.string.reminders_permission_missing)
            state.lateReminders > 0 -> pluralStringResource(R.plurals.medications_reminders_late, state.lateReminders, state.lateReminders)
            else -> null
        }
        ReminderLinkRow(
            enabled = state.remindersEnabled,
            onOpen = onOpenReminders,
            problem = problem,
            modifier = Modifier.padding(horizontal = LayoutMetrics.screenGutter),
        )
    }
    if (state.selectedRange == TimeRange.DAY) {
        dayContent(display, formatters, onTake, onSkip, onUndo, onTakeAll, onLogAsNeeded, onLogOther)
    } else {
        periodContent(display, state.selectedRange, formatters)
    }
    medicationList(R.string.medications_your_list, display.medications, formatters, onOpenMedication)
    medicationList(R.string.medications_archived, display.archived, formatters, onOpenMedication)
    // The list as a PDF, for a doctor or a pharmacist: the health report with the medications ticked and nothing else.
    item(key = "export-list") {
        OpenVitalsOutlinedButton(onClick = onExportList, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.medications_export_pdf))
        }
    }
    item(key = "registers") { MedicineRegistersCard(registers, onImportRegister, onRemoveRegister) }
}

private fun LazyListScope.dayContent(
    display: MedicationsDisplayState,
    formatters: DateTimeFormatterProvider,
    onTake: (MedicationDoseRow) -> Unit,
    onSkip: (MedicationDoseRow) -> Unit,
    onUndo: (MedicationDoseRow) -> Unit,
    onTakeAll: (MedicationTimeGroup) -> Unit,
    onLogAsNeeded: (AsNeededRow) -> Unit,
    onLogOther: (DoseEntryTarget) -> Unit,
) {
    if (display.groups.isEmpty() && display.beside.isEmpty()) {
        item(key = "nothing-due") {
            Text(
                text = stringResource(R.string.medications_nothing_due),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(Spacing.lg),
            )
        }
    }
    items(display.groups, key = { "time-${it.time}" }) { group ->
        DetailSectionCard(title = formatters.shortTime().format(group.time), modifier = Modifier.fillMaxWidth()) {
            group.doses.forEach { dose -> DoseRow(dose, formatters, onTake, onSkip, onUndo, onLogOther) }
            if (group.canLogAll) {
                OpenVitalsFilledButton(onClick = { onTakeAll(group) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.medications_log_all))
                }
            }
        }
    }
    if (display.beside.isNotEmpty()) {
        item(key = "beside") {
            DetailSectionCard(title = stringResource(R.string.medications_also_logged), modifier = Modifier.fillMaxWidth()) {
                display.beside.forEach { dose -> DoseRow(dose, formatters, onTake, onSkip, onUndo, onLogOther) }
            }
        }
    }
    if (display.asNeeded.isNotEmpty()) {
        item(key = "as-needed") {
            DetailSectionCard(title = stringResource(R.string.medical_timing_as_needed), modifier = Modifier.fillMaxWidth()) {
                display.asNeeded.forEach { row -> AsNeededItem(row, onLogAsNeeded, onLogOther) }
            }
        }
    }
}

private fun LazyListScope.periodContent(display: MedicationsDisplayState, range: TimeRange, formatters: DateTimeFormatterProvider) {
    item(key = "counts") {
        val title = stringResource(R.string.medications_doses_title)
        DetailSectionCard(title = title, modifier = Modifier.fillMaxWidth()) {
            if (display.counts.total > 0) {
                MedicationLogsChart(display.bars, range, chartSemanticSummary(title = title, summaryText = countsLine(display.counts)))
            }
            CountRows(display.counts)
        }
    }
    if (display.byMedication.isNotEmpty()) {
        item(key = "by-medication") {
            DetailSectionCard(title = stringResource(R.string.medications_by_medication), modifier = Modifier.fillMaxWidth()) {
                display.byMedication.forEach { row -> DetailRow(label = row.name, value = countsLine(row.counts)) }
            }
        }
    }
    if (display.dayCounts.isNotEmpty()) {
        item(key = "by-day") {
            DetailSectionCard(title = stringResource(R.string.medical_field_period), modifier = Modifier.fillMaxWidth()) {
                // Newest first: the days a person looks for are the last ones.
                display.dayCounts.asReversed().forEach { day ->
                    DetailRow(label = formatters.mediumDate().format(day.date), value = countsLine(day.counts))
                }
            }
        }
    }
}

private fun LazyListScope.medicationList(
    @StringRes titleRes: Int,
    rows: List<MedicationListRow>,
    formatters: DateTimeFormatterProvider,
    onOpenMedication: (String) -> Unit,
) {
    if (rows.isEmpty()) return
    item(key = "list-title-$titleRes") { SectionHeader(text = stringResource(titleRes)) }
    items(rows, key = { "medication-${it.id}" }) { row ->
        val locale = LocalConfiguration.current.locales[0]
        OpenVitalsListRow(
            title = listOfNotNull(row.name, row.strength?.let { strengthText(it, locale) }).joinToString(" · "),
            icon = row.form.icon,
            iconTint = medicationColor(row.color) ?: MaterialTheme.colorScheme.onSurface,
            supporting = listOfNotNull(scheduleText(row.schedule, formatters), row.supply?.let { supplyWords(LocalResources.current, it) })
                .joinToString(" · ").takeIf { it.isNotEmpty() },
            onClick = { onOpenMedication(row.id) },
        )
    }
}

/** A dose with what stands for it, and the buttons that change it: take or skip while open, undo once said. */
@Composable
private fun DoseRow(
    dose: MedicationDoseRow,
    formatters: DateTimeFormatterProvider,
    onTake: (MedicationDoseRow) -> Unit,
    onSkip: (MedicationDoseRow) -> Unit,
    onUndo: (MedicationDoseRow) -> Unit,
    onLogOther: (DoseEntryTarget) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Icon(imageVector = dose.form.icon, contentDescription = null, tint = medicationTint(dose.color))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = listOfNotNull(dose.name, dose.strength?.let { strengthText(it, locale) }).joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = listOfNotNull(
                        dose.quantity?.let { doseCountText(it, locale) },
                        stringResource(dose.standing.labelRes),
                        // When it was taken: the card's own time is only when it was due, and a dose beside the schedule has no card.
                        (dose.takenTime ?: dose.time?.takeIf { !dose.scheduled })?.let { formatters.shortTime().format(it) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (dose.standing == DoseStanding.NOT_LOGGED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            if (dose.isOpen) {
                OpenVitalsFilledButton(onClick = { onTake(dose) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.medications_taken))
                }
                OpenVitalsOutlinedButton(onClick = { onSkip(dose) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.medications_skip))
                }
            } else {
                OpenVitalsTextButton(onClick = { onUndo(dose) }) { Text(stringResource(R.string.medications_undo)) }
            }
            // Taken at another time, or another amount: for a dose still open, and to correct one logged as taken.
            if (dose.standing != DoseStanding.SKIPPED) OtherTimeButton { onLogOther(DoseEntryTarget.Dose(dose)) }
        }
    }
}

@Composable
private fun OtherTimeButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(imageVector = Icons.Outlined.Schedule, contentDescription = stringResource(R.string.medications_log_other))
    }
}

@Composable
private fun AsNeededItem(row: AsNeededRow, onLogAsNeeded: (AsNeededRow) -> Unit, onLogOther: (DoseEntryTarget) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Icon(imageVector = row.form.icon, contentDescription = null, tint = medicationTint(row.color))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = listOfNotNull(row.name, row.strength?.let { strengthText(it, locale) }).joinToString(" · "),
                style = MaterialTheme.typography.titleMedium,
            )
            if (row.takenCount > 0) {
                Text(
                    text = stringResource(R.string.medications_taken) + ": " + row.takenCount,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OpenVitalsOutlinedButton(onClick = { onLogAsNeeded(row) }) {
            Text(stringResource(R.string.medications_log_dose) + " · " + doseCountText(row.offeredQuantity, locale))
        }
        OtherTimeButton { onLogOther(DoseEntryTarget.AsNeeded(row)) }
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
