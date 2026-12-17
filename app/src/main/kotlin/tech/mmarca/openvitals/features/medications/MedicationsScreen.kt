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
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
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
    registersViewModel: MedicineRegistersViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val registers by registersViewModel.uiState.collectAsStateWithLifecycle()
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
    entry?.let { target -> DoseEntry(target, viewModel, dateTimeFormatterProvider, onDone = { entry = null }) }
    var archivedOpen by rememberSaveable { mutableStateOf(false) }
    val actions = remember(viewModel, registersViewModel, onAddMedication, onOpenMedication, onOpenReminders) {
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
            onAddMedication = onAddMedication,
            onOpenMedication = onOpenMedication,
            onOpenReminders = onOpenReminders,
            onDismissNotice = viewModel::onBetaNoticeDismissed,
            onToggleArchived = { archivedOpen = !archivedOpen },
            onImportRegister = registersViewModel::import,
            onRemoveRegister = registersViewModel::remove,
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
            registers = registers,
        )
    }
}

/**
 * The dialog for [target]. A dose already taken opens on the time and the amount it has; any other
 * on the time it is now and the amount the schedule asks for.
 */
@Composable
private fun DoseEntry(target: DoseEntryTarget, viewModel: MedicationsViewModel, formatters: DateTimeFormatterProvider, onDone: () -> Unit) {
    val now = remember(target) { viewModel.timeNow() }
    when (target) {
        is DoseEntryTarget.Dose -> MedicationDoseDialog(
            title = target.dose.name,
            initialTime = target.dose.takenTime ?: now,
            initialQuantity = target.dose.quantity ?: 1.0,
            formatters = formatters,
            isAhead = { time -> viewModel.takenAt(target.dose, time) == null },
            onDismiss = onDone,
            onConfirm = { time, quantity ->
                viewModel.takeAt(target.dose, time, quantity)
                onDone()
            },
        )
        is DoseEntryTarget.AsNeeded -> MedicationDoseDialog(
            title = target.row.name,
            initialTime = now,
            initialQuantity = target.row.offeredQuantity,
            formatters = formatters,
            isAhead = { time -> viewModel.asNeededAt(time) == null },
            onDismiss = onDone,
            onConfirm = { time, quantity ->
                viewModel.logAsNeededAt(target.row, time, quantity)
                onDone()
            },
        )
    }
}
