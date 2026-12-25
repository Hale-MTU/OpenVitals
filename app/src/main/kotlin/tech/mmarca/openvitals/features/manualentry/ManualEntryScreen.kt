package tech.mmarca.openvitals.features.manualentry

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.healthcalculations.model.VitalsMeasurementType
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.BodyMeasurementType
import tech.mmarca.openvitals.features.manualentry.phonesensor.AndroidPhoneOximetrySensor
import tech.mmarca.openvitals.features.manualentry.phonesensor.PhoneSensorMeasureEntryCard
import tech.mmarca.openvitals.ui.components.AppBarAction
import tech.mmarca.openvitals.ui.components.DeclareAppBar
import tech.mmarca.openvitals.ui.components.ScreenAppBar
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
fun ManualEntryScreen(
    viewModel: ManualEntryViewModel,
    onOpenHydrationEntry: () -> Unit,
    onOpenNutritionEntry: () -> Unit,
    onOpenActivityEntry: () -> Unit,
    onOpenMindfulnessEntry: () -> Unit,
    onOpenSleepEntry: () -> Unit,
    onOpenBodyCompositionEntry: () -> Unit,
    onOpenBodyMeasurementEntry: (BodyMeasurementType) -> Unit,
    onOpenVitalsMeasurementEntry: (VitalsMeasurementType) -> Unit,
    onOpenCycleEntry: () -> Unit,
    onOpenWorkoutPlans: () -> Unit = {},
    onOpenFoodEntry: () -> Unit = {},
    onOpenMedications: (() -> Unit)? = null,
    onOpenPhoneSensorMeasure: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // A tile only opens its entry screen, so the one dialog Health Connect allows is not spent here.
    val specs = manualEntryWidgetSpecs(
        isEditingWidgets = state.isEditingWidgets,
        onOpenHydrationEntry = viewModel::onHydrationWidgetTapped,
        onOpenNutritionEntry = viewModel::onNutritionWidgetTapped,
        onOpenFoodEntry = viewModel::onFoodWidgetTapped,
        onOpenActivityEntry = viewModel::onActivityWidgetTapped,
        onOpenMindfulnessEntry = viewModel::onMindfulnessWidgetTapped,
        onOpenSleepEntry = viewModel::onSleepWidgetTapped,
        onOpenBodyCompositionEntry = viewModel::onBodyCompositionWidgetTapped,
        onOpenBodyMeasurementEntry = viewModel::onBodyMeasurementWidgetTapped,
        onOpenVitalsMeasurementEntry = viewModel::onVitalsMeasurementWidgetTapped,
        onOpenCycleEntry = viewModel::onCycleWidgetTapped,
        // The plans screen carries its own gate, so the tile navigates directly.
        onOpenWorkoutPlans = onOpenWorkoutPlans,
        // Medications are the app's own and need no Health Connect grant, so this one navigates directly too.
        onOpenMedications = onOpenMedications,
    )
    val specsById = specs.associateBy { it.id }
    val visibleIds = state.widgets.filter { it in specsById }
    val hiddenSpecs = specs.filter { it.id !in visibleIds }

    val editingTint = MaterialTheme.colorScheme.primary
    DeclareAppBar(
        remember(state.isEditingWidgets, editingTint) {
            ScreenAppBar(
                actions = listOf(
                    AppBarAction(
                        icon = Icons.Outlined.Edit,
                        contentDescription = if (state.isEditingWidgets) {
                            R.string.cd_finish_manual_entry_editing
                        } else {
                            R.string.cd_edit_manual_entry_widgets
                        },
                        tint = if (state.isEditingWidgets) editingTint else null,
                        onClick = viewModel::toggleWidgetEdit,
                    ),
                ),
            )
        },
    )
    LaunchedEffect(state.pendingHydrationEntryNavigation) {
        if (state.pendingHydrationEntryNavigation) {
            viewModel.onHydrationEntryNavigationHandled()
            onOpenHydrationEntry()
        }
    }
    LaunchedEffect(state.pendingNutritionEntryNavigation) {
        if (state.pendingNutritionEntryNavigation) {
            viewModel.onNutritionEntryNavigationHandled()
            onOpenNutritionEntry()
        }
    }
    LaunchedEffect(state.pendingFoodEntryNavigation) {
        if (state.pendingFoodEntryNavigation) {
            viewModel.onFoodEntryNavigationHandled()
            onOpenFoodEntry()
        }
    }
    LaunchedEffect(state.pendingActivityEntryNavigation) {
        if (state.pendingActivityEntryNavigation) {
            viewModel.onActivityEntryNavigationHandled()
            onOpenActivityEntry()
        }
    }
    LaunchedEffect(state.pendingMindfulnessEntryNavigation) {
        if (state.pendingMindfulnessEntryNavigation) {
            viewModel.onMindfulnessEntryNavigationHandled()
            onOpenMindfulnessEntry()
        }
    }
    LaunchedEffect(state.pendingSleepEntryNavigation) {
        if (state.pendingSleepEntryNavigation) {
            viewModel.onSleepEntryNavigationHandled()
            onOpenSleepEntry()
        }
    }
    LaunchedEffect(state.pendingCycleEntryNavigation) {
        if (state.pendingCycleEntryNavigation) {
            viewModel.onCycleEntryNavigationHandled()
            onOpenCycleEntry()
        }
    }
    LaunchedEffect(state.pendingBodyCompositionEntryNavigation) {
        if (state.pendingBodyCompositionEntryNavigation) {
            viewModel.onBodyCompositionEntryNavigationHandled()
            onOpenBodyCompositionEntry()
        }
    }
    LaunchedEffect(state.pendingBodyEntryNavigation) {
        val type = state.pendingBodyEntryNavigation
        if (type != null) {
            viewModel.onBodyEntryNavigationHandled()
            onOpenBodyMeasurementEntry(type)
        }
    }
    LaunchedEffect(state.pendingVitalsEntryNavigation) {
        val type = state.pendingVitalsEntryNavigation
        if (type != null) {
            viewModel.onVitalsEntryNavigationHandled()
            onOpenVitalsMeasurementEntry(type)
        }
    }

    val context = LocalContext.current
    // Only the phones in SupportedPhones get the card.
    val hasPhoneSensor = remember(context) { AndroidPhoneOximetrySensor.isPresent(context) }

    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        if (hasPhoneSensor && !state.isEditingWidgets) {
            item {
                PhoneSensorMeasureEntryCard(
                    onClick = onOpenPhoneSensorMeasure,
                    modifier = Modifier.padding(horizontal = LayoutMetrics.screenGutter, vertical = Spacing.sm),
                )
            }
        }
        item {
            ManualEntryWidgetGrid(
                visibleIds = visibleIds,
                specsById = specsById,
                isEditingWidgets = state.isEditingWidgets,
                onMoveWidgetToTarget = viewModel::moveWidgetToTarget,
                onRemoveWidget = viewModel::removeWidget,
            )
        }
        if (state.isEditingWidgets) {
            hiddenManualEntryWidgets(
                hiddenSpecs = hiddenSpecs,
                onAddWidget = viewModel::addWidget,
            )
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
