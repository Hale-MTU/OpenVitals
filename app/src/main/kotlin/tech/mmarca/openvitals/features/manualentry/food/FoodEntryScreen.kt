package tech.mmarca.openvitals.features.manualentry.food

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.features.manualentry.rememberManualEntryWritePermissionRequester

@Composable
fun FoodEntryScreen(
    viewModel: FoodEntryViewModel,
    unitFormatter: UnitFormatter,
    onEntrySaved: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val requestWritePermissions = rememberManualEntryWritePermissionRequester {
        viewModel.refreshPermission()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }
    LaunchedEffect(state.saveCompleted) {
        if (state.saveCompleted) {
            viewModel.onSaveCompletedHandled()
            onEntrySaved()
        }
    }

    FoodTracker(
        state = state,
        unitFormatter = unitFormatter,
        onSaveCustomFood = viewModel::saveCustomFood,
        onLogFood = { food, amountGrams, entryTime ->
            viewModel.logFood(food, amountGrams, entryTime)
        },
        onDeleteCustomFood = viewModel::deleteCustomFood,
        onRequestWritePermission = {
            requestWritePermissions.launch(state.writePermissions)
        },
    )
}
