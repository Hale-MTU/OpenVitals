package tech.mmarca.openvitals.features.medications

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.reminders.hasNotificationPermission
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
    val context = LocalContext.current
    var canNotify by remember { mutableStateOf(hasNotificationPermission(context)) }
    // Reminders are turned on only once they can show: asking comes first, and a refusal leaves them off.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canNotify = granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
        if (canNotify) viewModel.setRemindersEnabled(true)
    }
    val turnOnReminders = {
        if (canNotify || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            viewModel.setRemindersEnabled(true)
        } else {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canNotify = hasNotificationPermission(context)
        viewModel.resume()
    }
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
            canNotify = canNotify,
            onTurnOnReminders = turnOnReminders,
            onTurnOffReminders = { viewModel.setRemindersEnabled(false) },
            onFollowUpChange = viewModel::setFollowUpEnabled,
        )
    }
}
