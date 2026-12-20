package tech.mmarca.openvitals.features.medications

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.core.performance.LoadCoordinator
import tech.mmarca.openvitals.core.period.PeriodLoadQuery
import tech.mmarca.openvitals.core.period.PeriodSelection
import tech.mmarca.openvitals.core.period.PeriodSelectionDriver
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.core.period.WeekPeriodMode
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.MedicationPreferences
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.data.repository.contract.PeriodPreferences
import tech.mmarca.openvitals.data.repository.contract.suppliesLeft
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderSettings
import tech.mmarca.openvitals.navigation.selectedDayOrNull

@Immutable
data class MedicationsUiState(
    val isLoading: Boolean = true,
    val selectedRange: TimeRange = TimeRange.DAY,
    val selectedDate: LocalDate = LocalDate.now(),
    val weekPeriodMode: WeekPeriodMode = WeekPeriodMode.MONDAY_TO_SUNDAY,
    val display: MedicationsDisplayState = MedicationsDisplayState(),
    val betaNoticeSeen: Boolean = true,
    val remindersEnabled: Boolean = false,
    /** Reminders of the last seven days that arrived late or not at all, as far as this phone can tell. */
    val lateReminders: Int = 0,
    val error: ScreenError? = null,
)

/**
 * The medications screen: a day's doses and the way to log them, or a longer period's counts.
 * It reads again after every change to a medication or a dose, whoever made it, so a dose logged
 * from a reminder shows without a refresh.
 */
@HiltViewModel
class MedicationsViewModel(
    private val repository: MedicationRepository,
    private val periodPreferences: PeriodPreferences,
    private val preferences: MedicationPreferences,
    private val reminders: MedicationReminderSettings,
    private val dispatchers: DispatcherProvider,
    initialDate: LocalDate?,
    private val clock: () -> ZonedDateTime = ZonedDateTime::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val doseNutrition: MedicationDoseNutrition = NoMedicationDoseNutrition,
) : ViewModel() {

    @Inject
    constructor(
        repository: MedicationRepository,
        periodPreferences: PeriodPreferences,
        preferences: MedicationPreferences,
        reminders: MedicationReminderSettings,
        dispatchers: DispatcherProvider,
        savedStateHandle: SavedStateHandle,
        doseNutrition: MedicationDoseNutrition,
    ) : this(repository, periodPreferences, preferences, reminders, dispatchers, savedStateHandle.selectedDayOrNull(), doseNutrition = doseNutrition)

    // The screen is where doses are logged, so it always opens on a day: today, or the one asked for.
    private val periodDriver = PeriodSelectionDriver(
        initialRange = TimeRange.DAY,
        initialDate = initialDate ?: clock().toLocalDate(),
        initialWeekPeriodMode = periodPreferences.weekPeriodMode,
    )
    private val _uiState = MutableStateFlow(
        MedicationsUiState(
            selectedRange = TimeRange.DAY,
            selectedDate = periodDriver.selection.selectedDate,
            weekPeriodMode = periodPreferences.weekPeriodMode,
            betaNoticeSeen = preferences.betaNoticeSeen,
            remindersEnabled = reminders.enabled(),
        ),
    )
    val uiState: StateFlow<MedicationsUiState> = _uiState.asStateFlow()
    private val loadCoordinator = LoadCoordinator()
    private val actions = MedicationDoseActions(repository, viewModelScope, clock, newId, doseNutrition) { error ->
        _uiState.update { it.copy(error = error) }
    }

    init {
        viewModelScope.launch {
            periodPreferences.weekPeriodModeFlow.drop(1).collect { mode ->
                periodDriver.weekPeriodMode = mode
                _uiState.update { it.copy(weekPeriodMode = mode) }
                if (_uiState.value.selectedRange == TimeRange.WEEK) load()
            }
        }
        viewModelScope.launch { repository.changes().collect { load(quiet = true) } }
        load()
    }

    fun selectRange(range: TimeRange) = move(periodDriver.selectRange(range))

    fun previousPeriod() = move(periodDriver.previousPeriod())

    fun nextPeriod() {
        periodDriver.nextPeriod()?.let(::move)
    }

    fun selectDate(date: LocalDate) = move(periodDriver.selectDate(date))

    fun selectDay(date: LocalDate) = move(periodDriver.selectDay(date))

    /** Back on screen: the day may have turned, a dose may have come due, and the reminders may have been switched in Settings. */
    fun resume() {
        periodDriver.resumeCurrentPeriod()?.let(::applySelection)
        _uiState.update { it.copy(remindersEnabled = reminders.enabled()) }
        load(quiet = true)
    }

    fun onBetaNoticeDismissed() {
        preferences.betaNoticeSeen = true
        _uiState.update { it.copy(betaNoticeSeen = true) }
    }

    fun take(dose: MedicationDoseRow) = actions.take(dose)

    fun skip(dose: MedicationDoseRow) = actions.skip(dose)

    fun undo(dose: MedicationDoseRow) = actions.undo(dose)

    fun takeAll(group: MedicationTimeGroup) = actions.takeAll(group.doses)

    fun timeNow(): LocalTime = actions.timeNow()

    fun takenAt(dose: MedicationDoseRow, time: LocalTime): ZonedDateTime? = actions.takenAt(dose, time)

    fun takeAt(dose: MedicationDoseRow, time: LocalTime, quantity: Double) = actions.takeAt(dose, time, quantity)

    fun isToday(date: LocalDate): Boolean = actions.isToday(date)

    fun today(): LocalDate = clock().toLocalDate()

    /** When a dose taken at [time] on [date] would be, or null while that is still ahead. */
    fun asNeededAt(date: LocalDate, time: LocalTime): ZonedDateTime? = actions.asNeededAt(date, time)

    /** A dose of a medication taken when needed, taken now. Only today's: on a day before, the screen asks for the time. */
    fun logAsNeeded(row: AsNeededRow) = actions.logAsNeeded(row, _uiState.value.selectedDate)

    /**
     * A dose taken at [time] on [date], with [quantity]: as needed, or beside a schedule. The dialog
     * opens on the day shown; when another day was picked, the screen goes to that day, where the
     * dose shows.
     */
    fun logAsNeededAt(row: AsNeededRow, date: LocalDate, time: LocalTime, quantity: Double) {
        if (actions.asNeededAt(date, time) == null) return
        actions.logAsNeededAt(row, date, time, quantity)
        if (date != _uiState.value.selectedDate) selectDay(date)
    }

    fun load(quiet: Boolean = false) {
        loadCoordinator.launch(viewModelScope) load@{
            val now = clock()
            val query = PeriodLoadQuery(
                range = periodDriver.selection.selectedRange,
                anchorDate = periodDriver.selection.selectedDate,
                today = now.toLocalDate(),
                weekPeriodMode = _uiState.value.weekPeriodMode,
            )
            val period = query.windows.current
            if (!quiet) _uiState.update { it.copy(isLoading = true, error = null) }
            runCatching {
                val plans = repository.plans()
                val logs = repository.doses(period.start, period.end)
                val supplies = repository.suppliesLeft(plans)
                val display = withContext(dispatchers.default) {
                    MedicationsPresentationMapper.build(plans, logs, period, query.range, now.toLocalDateTime(), supplies)
                }
                display to reminders.lateOrMissedLastWeek()
            }.onSuccess { (display, late) ->
                if (isCurrent) _uiState.update { it.copy(isLoading = false, display = display, lateReminders = late, error = null) }
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                if (isCurrent) _uiState.update { it.copy(isLoading = false, error = failure.toScreenError(logTag = TAG)) }
            }
        }
    }

    private fun move(selection: PeriodSelection) {
        applySelection(selection)
        load()
    }

    private fun applySelection(selection: PeriodSelection) {
        _uiState.update { it.copy(selectedRange = selection.selectedRange, selectedDate = selection.selectedDate) }
    }

    private companion object {
        const val TAG = "Medications"
    }
}
