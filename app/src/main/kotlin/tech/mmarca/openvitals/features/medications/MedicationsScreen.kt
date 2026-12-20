package tech.mmarca.openvitals.features.medications

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.reminders.hasNotificationPermission
import tech.mmarca.openvitals.ui.components.AppBarAction
import tech.mmarca.openvitals.ui.components.DeclareAppBar
import tech.mmarca.openvitals.ui.components.MetricDetailScaffold
import tech.mmarca.openvitals.ui.components.ScreenAppBar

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
    onExportList: () -> Unit = {},
    onOpenReminders: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var canNotify by remember { mutableStateOf(hasNotificationPermission(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canNotify = hasNotificationPermission(context)
        viewModel.resume()
    }
    // Adding a medication and the list as a PDF are not what the screen is opened for: they sit in the app bar.
    val hasMedications = state.display.hasMedications
    DeclareAppBar(
        remember(hasMedications, onAddMedication, onExportList) {
            ScreenAppBar(
                actions = listOfNotNull(
                    AppBarAction(Icons.Outlined.PictureAsPdf, R.string.medications_export_pdf, onClick = onExportList).takeIf { hasMedications },
                    AppBarAction(Icons.Outlined.Add, R.string.medications_add, onClick = onAddMedication),
                ),
            )
        },
    )
    var entry by remember { mutableStateOf<DoseEntryTarget?>(null) }
    var choosing by remember { mutableStateOf(false) }
    if (choosing) {
        MedicationChoiceDialog(
            rows = state.display.loggable,
            onDismiss = { choosing = false },
            onChoose = { row ->
                choosing = false
                entry = DoseEntryTarget.AsNeeded(row)
            },
        )
    }
    entry?.let { target ->
        DoseEntry(
            target = target,
            logging = DoseLogging(
                timeNow = viewModel::timeNow,
                day = { viewModel.uiState.value.selectedDate },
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
    var archivedOpen by rememberSaveable { mutableStateOf(false) }
    val actions = remember(viewModel, onAddMedication, onOpenMedication, onOpenReminders) {
        MedicationsScreenActions(
            dose = DoseRowActions(
                onTake = viewModel::take,
                onSkip = viewModel::skip,
                onUndo = viewModel::undo,
                onLogOther = { dose -> entry = DoseEntryTarget.Dose(dose) },
                onOpenMedication = onOpenMedication,
            ),
            onTakeAll = viewModel::takeAll,
            // On a day before today the time is the user's to give: none is guessed for it.
            onLogAsNeeded = { row ->
                if (viewModel.isToday(viewModel.uiState.value.selectedDate)) viewModel.logAsNeeded(row) else entry = DoseEntryTarget.AsNeeded(row)
            },
            onLogAsNeededOther = { row -> entry = DoseEntryTarget.AsNeeded(row) },
            // A dose beside the schedule always asks its time and amount: one tap would too easily log one more than was taken.
            onLogAnother = {
                val rows = viewModel.uiState.value.display.loggable
                if (rows.size == 1) entry = DoseEntryTarget.AsNeeded(rows.single()) else choosing = true
            },
            onAddMedication = onAddMedication,
            onOpenMedication = onOpenMedication,
            onOpenReminders = onOpenReminders,
            onDismissNotice = viewModel::onBetaNoticeDismissed,
            onToggleArchived = { archivedOpen = !archivedOpen },
        )
    }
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
        weekPeriodMode = state.weekPeriodMode,
    ) {
        medicationsContent(
            state = state,
            formatters = dateTimeFormatterProvider,
            actions = actions,
            canNotify = canNotify,
            archivedOpen = archivedOpen,
        )
    }
}
