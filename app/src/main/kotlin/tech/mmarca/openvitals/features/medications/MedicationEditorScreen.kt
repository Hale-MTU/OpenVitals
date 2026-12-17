package tech.mmarca.openvitals.features.medications

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.resolve
import tech.mmarca.openvitals.domain.medication.MedicationProblem
import tech.mmarca.openvitals.ui.components.DeclareAppBar
import tech.mmarca.openvitals.ui.components.FullScreenLoading
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.ScreenAppBar
import tech.mmarca.openvitals.ui.components.ScreenErrorContent
import tech.mmarca.openvitals.ui.components.StepBar
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * Adds or edits a medication. What it is and when it is taken come first; what most medications
 * do without is folded under "More details", the supply and the nutrients. A save refused scrolls
 * to the first thing wrong, and leaving with changes not saved asks first.
 */
@Composable
fun MedicationEditorScreen(
    viewModel: MedicationEditorViewModel,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onDone: () -> Unit,
    onOpenMedicineNames: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val title = stringResource(if (state.isEdit) R.string.medications_edit else R.string.medications_add)
    DeclareAppBar(remember(title) { ScreenAppBar(title = title) })
    LaunchedEffect(state.saved) { if (state.saved) onDone() }
    var confirmingLeave by remember { mutableStateOf(false) }
    BackHandler(enabled = viewModel.hasChanges(state)) { confirmingLeave = true }
    if (confirmingLeave) {
        AlertDialog(
            onDismissRequest = { confirmingLeave = false },
            title = { Text(stringResource(R.string.medications_discard_title)) },
            text = { Text(stringResource(R.string.medications_discard_body)) },
            confirmButton = {
                OpenVitalsTextButton(onClick = {
                    confirmingLeave = false
                    onDone()
                }) { Text(stringResource(R.string.action_discard)) }
            },
            dismissButton = {
                OpenVitalsTextButton(onClick = { confirmingLeave = false }) { Text(stringResource(R.string.medications_keep_editing)) }
            },
        )
    }
    val listState = rememberLazyListState()
    LaunchedEffect(state.problems) {
        state.problems.minOfOrNull { it.item }?.let { listState.animateScrollToItem(it) }
    }
    when {
        state.isLoading -> FullScreenLoading()
        state.error == ScreenError.NotFound -> ScreenErrorContent(ScreenError.NotFound)
        else -> Column(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                state = listState,
                contentPadding = PaddingValues(LayoutMetrics.screenGutter),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                item { MedicationIdentitySection(state, viewModel::update, viewModel::onNameChange, viewModel::pick, onOpenMedicineNames) }
                item { MedicationScheduleSection(state, dateTimeFormatterProvider, viewModel::update, viewModel::addTime, viewModel::removeTime) }
                item { MedicationDetailsSection(state, viewModel::update) }
                item { MedicationSupplySection(state, viewModel::update) }
                item { MedicationNutrientsSection(state, viewModel::addNutrient, viewModel::setNutrientAmount, viewModel::removeNutrient, viewModel::setNutrientUnit) }
                state.error?.let { error ->
                    item { Text(text = error.resolve().orEmpty(), color = MaterialTheme.colorScheme.error) }
                }
            }
            StepBar(nextLabel = stringResource(R.string.action_save), onNext = if (state.isSaving) null else viewModel::save)
        }
    }
}

/** The item of the form a problem is shown in, in the order of [MedicationEditorScreen]'s list. */
private val MedicationProblem.item: Int
    get() = when (this) {
        MedicationProblem.NAME_MISSING, MedicationProblem.STRENGTH_NOT_POSITIVE -> 0
        MedicationProblem.NO_TIMES,
        MedicationProblem.DUPLICATE_TIME,
        MedicationProblem.QUANTITY_NOT_POSITIVE,
        MedicationProblem.NO_DAYS,
        MedicationProblem.INTERVAL_OUT_OF_RANGE,
        MedicationProblem.CYCLE_OUT_OF_RANGE,
        -> 1
        MedicationProblem.END_BEFORE_START -> 2
        MedicationProblem.SUPPLY_AMOUNT -> 3
        MedicationProblem.NUTRIENT_AMOUNT -> 4
    }
