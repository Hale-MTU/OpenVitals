package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.layout.Arrangement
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

/** One medication: what it is, its schedule, its recent doses, and the ways to edit, archive or delete it. */
@Composable
fun MedicationDetailScreen(
    viewModel: MedicationDetailViewModel,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onEdit: (String) -> Unit,
    onDeleted: () -> Unit,
    onOpenRecord: (MedicalRecordRef) -> Unit = {},
    onOpenMedicalRecords: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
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
            onArchive = viewModel::archive,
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
    onArchive: () -> Unit,
    onUnarchive: () -> Unit,
    onRefill: (Double) -> Unit,
    nutrients: @Composable () -> Unit,
    record: @Composable () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val section = Modifier.fillMaxWidth()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(LayoutMetrics.screenGutter),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        item {
            DetailSectionCard(title = state.name, modifier = section) {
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
        if (state.nutrients.isNotEmpty()) {
            item { nutrients() }
        }
        item {
            DetailSectionCard(title = stringResource(R.string.medications_schedule), modifier = section) {
                scheduleText(state.schedule, formatters)?.let { Text(text = it, style = MaterialTheme.typography.bodyLarge) }
                state.nextDose?.let { next ->
                    DetailRow(label = stringResource(R.string.medications_next_dose), value = formatters.mediumDateTime().format(next.at))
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
        state.supply?.let { supply ->
            item { MedicationSupplyCard(supply, state.supplyLastsUntil, formatters, onRefill, section) }
        }
        item {
            DetailSectionCard(title = stringResource(R.string.medications_last_30_days), modifier = section) {
                CountRows(state.recent)
            }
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
