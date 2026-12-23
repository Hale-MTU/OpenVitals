package tech.mmarca.openvitals.features.sleep

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.core.presentation.resolve
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.ErrorMessage
import tech.mmarca.openvitals.ui.components.FullScreenLoading
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
fun SleepDetailScreen(
    viewModel: SleepDetailViewModel,
    unitFormatter: UnitFormatter,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onEditEntry: (String) -> Unit,
    onEntryDeleted: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val error = state.error
    val session = state.session

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onResume()
    }

    when {
        state.isLoading -> FullScreenLoading()
        error != null -> ErrorMessage(message = error.resolve().orEmpty())
        session != null -> SleepDetailContent(
            session = session,
            note = state.note,
            noteSaveFailed = state.noteSaveFailed,
            onSaveNote = viewModel::saveNote,
            editableEntries = state.editableEntries,
            isDeletingEntry = state.isDeleting,
            deleteError = state.deleteError,
            onEditEntry = onEditEntry,
            onDeleteEntry = { id -> viewModel.deleteEntry(id, onEntryDeleted) },
            unitFormatter = unitFormatter,
            dateTimeFormatterProvider = dateTimeFormatterProvider,
        )
    }
}

@Composable
internal fun SleepDetailContent(
    session: SleepData,
    note: String?,
    noteSaveFailed: Boolean,
    onSaveNote: (String) -> Unit,
    unitFormatter: UnitFormatter,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    editableEntries: List<SleepData> = emptyList(),
    isDeletingEntry: Boolean = false,
    deleteError: ScreenError? = null,
    onEditEntry: (String) -> Unit = {},
    onDeleteEntry: (String) -> Unit = {},
) {
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            SleepSummaryCard(
                session = session,
                unitFormatter = unitFormatter,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        if (editableEntries.isNotEmpty()) {
            item {
                SleepEntriesCard(
                    entries = editableEntries,
                    isDeleting = isDeletingEntry,
                    deleteError = deleteError,
                    onEdit = onEditEntry,
                    onDelete = onDeleteEntry,
                    unitFormatter = unitFormatter,
                    dateTimeFormatterProvider = dateTimeFormatterProvider,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LayoutMetrics.screenGutter, vertical = Spacing.xs),
                )
            }
        }
        item {
            SleepNoteCard(
                note = note,
                saveFailed = noteSaveFailed,
                onSave = onSaveNote,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LayoutMetrics.screenGutter, vertical = Spacing.xs),
            )
        }
        item {
            SleepStageBreakdownCard(
                session = session,
                unitFormatter = unitFormatter,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        item {
            SleepSessionDetailsCard(
                session = session,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (session.stages.isNotEmpty()) {
            item {
                DetailSectionCard(
                    title = stringResource(R.string.detail_stage_events),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.summary_recorded_stages,
                            session.stages.size,
                            unitFormatter.count(session.stages.size),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(session.stages.sortedBy { it.startTime }) { stage ->
                SleepStageEventRow(
                    stage = stage,
                    unitFormatter = unitFormatter,
                    dateTimeFormatterProvider = dateTimeFormatterProvider,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
