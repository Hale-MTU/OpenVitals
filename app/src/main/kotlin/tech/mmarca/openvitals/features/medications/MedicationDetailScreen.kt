package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.layout.Arrangement
import tech.mmarca.openvitals.ui.components.ReminderLinkRow
import java.time.LocalDate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.features.medical.labelRes
import tech.mmarca.openvitals.domain.medical.SummaryField
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import tech.mmarca.openvitals.domain.usecase.MedicationRecordState
import tech.mmarca.openvitals.ui.components.AppBarAction
import tech.mmarca.openvitals.ui.components.DeclareAppBar
import tech.mmarca.openvitals.ui.components.DetailRow
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.FullScreenLoading
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.ScreenAppBar
import tech.mmarca.openvitals.ui.components.ScreenErrorContent
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * One medication: how it is taken and whether this phone reminds of it, what is left, its doses
 * of the last days to be put right from here, then what it is, and the ways to edit, archive or
 * delete it.
 */
@Composable
fun MedicationDetailScreen(
    viewModel: MedicationDetailViewModel,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onEdit: (String) -> Unit,
    onDeleted: () -> Unit,
    onOpenRecord: (MedicalRecordRef) -> Unit = {},
    onOpenMedicalRecords: () -> Unit = {},
    onOpenReminders: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    var confirmingArchive by rememberSaveable { mutableStateOf(false) }
    var entry by remember { mutableStateOf<DoseEntryTarget?>(null) }
    entry?.let { target ->
        DoseEntry(
            target = target,
            logging = DoseLogging(
                timeNow = viewModel::timeNow,
                day = viewModel::today,
                today = viewModel::today,
                takenAt = viewModel::takenAt,
                takeAt = viewModel::takeAt,
                asNeededAt = viewModel::asNeededAt,
                logAsNeededAt = viewModel::logAsNeededAt,
            ),
            formatters = dateTimeFormatterProvider,
            onDone = { entry = null },
        )
    }
    val doseActions = remember(viewModel) {
        DoseRowActions(
            onTake = viewModel::take,
            onSkip = viewModel::skip,
            onUndo = viewModel::undo,
            onLogOther = { dose -> entry = DoseEntryTarget.Dose(dose) },
        )
    }
    LaunchedEffect(state.deleted) { if (state.deleted) onDeleted() }
    val id = state.id.takeIf { !state.isLoading && state.error == null }
    val title = state.nickname?.takeIf { it.isNotBlank() } ?: state.name
    DeclareAppBar(
        remember(id, title) {
            ScreenAppBar(
                title = title.takeIf { it.isNotBlank() },
                actions = listOfNotNull(
                    id?.let { AppBarAction(Icons.Outlined.Edit, R.string.action_edit) { onEdit(it) } },
                    id?.let { AppBarAction(Icons.Outlined.Delete, R.string.action_delete) { confirmingDelete = true } },
                ),
            )
        },
    )
    when {
        state.isLoading -> FullScreenLoading()
        state.error != null -> ScreenErrorContent(state.error!!)
        else -> MedicationDetailContent(
            state = state,
            formatters = dateTimeFormatterProvider,
            doseActions = doseActions,
            onLogAsNeeded = viewModel::logAsNeeded,
            onLogAsNeededOther = { row -> entry = DoseEntryTarget.AsNeeded(row) },
            onOpenReminders = onOpenReminders,
            // Archiving stops every dose from coming due, so it asks first; taking it up again does not need to.
            onArchive = { confirmingArchive = true },
            onUnarchive = viewModel::unarchive,
            onRefill = viewModel::refill,
            nutrients = {
                MedicationNutrientsCard(
                    nutrients = state.nutrients,
                    canWrite = state.canWriteNutrition,
                    permissions = state.nutritionPermissions,
                    onLookAgain = viewModel::checkNutritionAccess,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            record = {
                MedicationRecordCard(
                    record = state.record,
                    permissions = state.recordPermissions,
                    firstRequestDone = state.recordFirstRequestDone,
                    onOpenRecord = onOpenRecord,
                    onOpenMedicalRecords = onOpenMedicalRecords,
                    onAccessRequested = viewModel::onRecordAccessRequested,
                    onLookAgain = viewModel::syncRecord,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }
    if (confirmingArchive) {
        AlertDialog(
            onDismissRequest = { confirmingArchive = false },
            title = { Text(stringResource(R.string.medications_archive_title)) },
            text = { Text(stringResource(R.string.medications_archive_body)) },
            confirmButton = {
                OpenVitalsTextButton(
                    onClick = {
                        confirmingArchive = false
                        viewModel.archive()
                    },
                ) { Text(stringResource(R.string.medications_archive)) }
            },
            dismissButton = { OpenVitalsTextButton(onClick = { confirmingArchive = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(stringResource(R.string.medications_delete_title)) },
            text = {
                val body = stringResource(R.string.medications_delete_body)
                // Said only when the page shows the record, which is when the delete takes it along.
                val recordToo = stringResource(R.string.medications_delete_record_too).takeIf { state.record is MedicationRecordState.Mirrored }
                // What its doses added to nutrition is history, and stays.
                val nutritionStays = stringResource(R.string.medications_delete_nutrition_stays).takeIf { state.nutrients.isNotEmpty() }
                Text(listOfNotNull(body, recordToo, nutritionStays).joinToString(" "))
            },
            confirmButton = {
                OpenVitalsTextButton(
                    onClick = {
                        confirmingDelete = false
                        viewModel.delete()
                    },
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { OpenVitalsTextButton(onClick = { confirmingDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun MedicationDetailContent(
    state: MedicationDetailUiState,
    formatters: DateTimeFormatterProvider,
    doseActions: DoseRowActions,
    onLogAsNeeded: (AsNeededRow) -> Unit,
    onLogAsNeededOther: (AsNeededRow) -> Unit,
    onOpenReminders: () -> Unit,
    onArchive: () -> Unit,
    onUnarchive: () -> Unit,
    onRefill: (Double) -> Unit,
    nutrients: @Composable () -> Unit,
    record: @Composable () -> Unit,
) {
    val section = Modifier.fillMaxWidth()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(LayoutMetrics.screenGutter),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        item { ScheduleCard(state, formatters, onLogAsNeeded, onLogAsNeededOther, onOpenReminders, section) }
        state.supply?.let { supply ->
            item { MedicationSupplyCard(supply, state.supplyLastsUntil, state.supplyRemindAt, formatters, onRefill, section) }
        }
        if (state.recentDays.isNotEmpty()) {
            item { RecentDosesCard(state.recentDays, formatters, doseActions, section) }
        }
        item {
            DetailSectionCard(title = stringResource(R.string.medications_last_30_days), modifier = section) {
                CountRows(state.recent)
            }
        }
        item { DetailsCard(state, formatters, section) }
        if (state.nutrients.isNotEmpty()) {
            item { nutrients() }
        }
        if (state.record != MedicationRecordState.Unknown && state.record != MedicationRecordState.Unavailable) {
            item { record() }
        }
        item {
            OpenVitalsOutlinedButton(onClick = if (state.archived) onUnarchive else onArchive, modifier = section) {
                Text(stringResource(if (state.archived) R.string.medications_unarchive else R.string.medications_archive))
            }
        }
    }
}

/**
 * How it is taken: the schedule in words, each time with its amount, the next dose, and whether
 * this phone reminds of it. A medication taken as needed logs a dose from here.
 */
@Composable
private fun ScheduleCard(
    state: MedicationDetailUiState,
    formatters: DateTimeFormatterProvider,
    onLogAsNeeded: (AsNeededRow) -> Unit,
    onLogAsNeededOther: (AsNeededRow) -> Unit,
    onOpenReminders: () -> Unit,
    modifier: Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    DetailSectionCard(title = stringResource(R.string.medications_schedule), modifier = modifier) {
        scheduleText(state.schedule, formatters)?.let { Text(text = it, style = MaterialTheme.typography.bodyLarge) }
        state.schedule.times.forEach { dose ->
            DetailRow(label = formatters.shortTime().format(dose.time), value = doseCountText(dose.quantity, locale))
        }
        state.asNeededQuantity?.let { DetailRow(label = stringResource(R.string.medications_field_amount), value = doseCountText(it, locale)) }
        state.nextDose?.let { next ->
            DetailRow(label = stringResource(R.string.medications_next_dose), value = nextDoseText(next, formatters))
        }
        state.remindersOn?.let { on ->
            ReminderLinkRow(enabled = on, onOpen = onOpenReminders)
        }
        state.asNeeded?.let { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OpenVitalsOutlinedButton(onClick = { onLogAsNeeded(row) }) {
                    Text(stringResource(R.string.medications_log_dose) + " · " + doseCountText(row.offeredQuantity, locale))
                }
                OpenVitalsTextButton(onClick = { onLogAsNeededOther(row) }) { Text(stringResource(R.string.medications_log_other)) }
            }
        }
        // A dose the schedule does not ask for always asks its time and amount: one tap would too easily log one more.
        state.logAnother?.let { row ->
            OpenVitalsOutlinedButton(onClick = { onLogAsNeededOther(row) }) { Text(stringResource(R.string.medications_log_another)) }
        }
        if (state.archived) {
            Text(
                text = stringResource(R.string.medications_archived_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Its doses of the last days, today first, each with the check and the menu the day's screen has. */
@Composable
private fun RecentDosesCard(days: List<RecentDay>, formatters: DateTimeFormatterProvider, actions: DoseRowActions, modifier: Modifier) {
    val today = LocalDate.now()
    DetailSectionCard(title = stringResource(R.string.medications_recent_doses), modifier = modifier) {
        days.forEachIndexed { index, day ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = when (day.date) {
                    today -> stringResource(R.string.period_today)
                    today.minusDays(1) -> stringResource(R.string.period_yesterday)
                    else -> formatters.mediumDate().format(day.date)
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            day.doses.forEach { dose ->
                // On its own page the medication is known: the time tells its doses apart.
                MedicationDoseLine(dose, formatters, actions, label = dose.time?.let { formatters.shortTime().format(it) } ?: dose.name)
            }
        }
    }
}

/** What it is: the name the register gives it, its form, strength and substance, the days it is taken between, and the note. */
@Composable
private fun DetailsCard(state: MedicationDetailUiState, formatters: DateTimeFormatterProvider, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    DetailSectionCard(title = state.name, modifier = modifier) {
        DetailRow(label = stringResource(R.string.medications_field_form), value = stringResource(state.form.labelRes))
        state.strength?.let { DetailRow(label = stringResource(R.string.medications_field_strength), value = strengthText(it, locale)) }
        state.activeIngredient?.takeIf { it.isNotBlank() }?.let { DetailRow(label = stringResource(SummaryField.INGREDIENT.labelRes), value = it) }
        state.startDate?.let { DetailRow(label = stringResource(R.string.medical_entry_date_started), value = formatters.mediumDate().format(it)) }
        state.endDate?.let { DetailRow(label = stringResource(R.string.medical_entry_date_ended), value = formatters.mediumDate().format(it)) }
        if (state.note.isNotBlank()) {
            DetailRow(label = stringResource(SummaryField.NOTE.labelRes), value = state.note)
        }
    }
}
