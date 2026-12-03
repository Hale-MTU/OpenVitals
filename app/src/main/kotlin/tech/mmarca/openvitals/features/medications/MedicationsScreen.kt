package tech.mmarca.openvitals.features.medications

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.ui.components.MetricAction
import tech.mmarca.openvitals.ui.components.MetricDetailScaffold

/**
 * The medications screen. It is not behind the Health Connect shell: a medication, its schedule
 * and its doses are the app's own, and the screen works where Health Connect does not.
 */
@Composable
fun MedicationsScreen(
    viewModel: MedicationsViewModel,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onAddMedication: () -> Unit,
    onOpenMedication: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.resume() }
    if (!state.betaNoticeSeen) {
        MedicationBetaNotice(onDismiss = viewModel::onBetaNoticeDismissed)
    }
    val add = remember(onAddMedication) { MetricAction(R.string.medications_add, Icons.Outlined.Add, onAddMedication) }
    MetricDetailScaffold(
        isLoading = state.isLoading,
        selectedRange = state.selectedRange,
        selectedDate = state.selectedDate,
        screenError = state.error,
        onRefresh = { viewModel.load() },
        onSelectRange = viewModel::selectRange,
        onPreviousPeriod = viewModel::previousPeriod,
        onNextPeriod = viewModel::nextPeriod,
        onSelectDate = viewModel::selectDate,
        onSelectDay = viewModel::selectDay,
        primaryAction = add,
        weekPeriodMode = state.weekPeriodMode,
    ) {
        medicationsContent(
            state = state,
            formatters = dateTimeFormatterProvider,
            onTake = viewModel::take,
            onSkip = viewModel::skip,
            onUndo = viewModel::undo,
            onTakeAll = viewModel::takeAll,
            onLogAsNeeded = viewModel::logAsNeeded,
            onOpenMedication = onOpenMedication,
        )
    }
}
