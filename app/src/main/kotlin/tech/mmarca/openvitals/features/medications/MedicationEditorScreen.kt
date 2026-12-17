package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.resolve
import tech.mmarca.openvitals.ui.components.DeclareAppBar
import tech.mmarca.openvitals.ui.components.FullScreenLoading
import tech.mmarca.openvitals.ui.components.ScreenAppBar
import tech.mmarca.openvitals.ui.components.ScreenErrorContent
import tech.mmarca.openvitals.ui.components.StepBar
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/** Adds or edits a medication, in one form: what it is, then when it is taken. */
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
    when {
        state.isLoading -> FullScreenLoading()
        state.error == ScreenError.NotFound -> ScreenErrorContent(ScreenError.NotFound)
        else -> Column(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(LayoutMetrics.screenGutter),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                item { MedicationIdentitySection(state, viewModel::update, viewModel::onNameChange, viewModel::pick, onOpenMedicineNames) }
                item { MedicationScheduleSection(state, dateTimeFormatterProvider, viewModel::update, viewModel::addTime, viewModel::removeTime) }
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
