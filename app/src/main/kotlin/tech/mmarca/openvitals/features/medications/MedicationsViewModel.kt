package tech.mmarca.openvitals.features.medications

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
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
import tech.mmarca.openvitals.core.period.PeriodRangePreferenceKey
import tech.mmarca.openvitals.core.period.PeriodSelection
import tech.mmarca.openvitals.core.period.PeriodSelectionDriver
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.core.period.WeekPeriodMode
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.MedicationPreferences
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.data.repository.contract.PeriodPreferences
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseSlot
import tech.mmarca.openvitals.domain.medication.DoseStatus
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
    val followUpEnabled: Boolean = true,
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
) : ViewModel() {

    @Inject
    constructor(
        repository: MedicationRepository,
        periodPreferences: PeriodPreferences,
        preferences: MedicationPreferences,
        reminders: MedicationReminderSettings,
        dispatchers: DispatcherProvider,
        savedStateHandle: SavedStateHandle,
    ) : this(repository, periodPreferences, preferences, reminders, dispatchers, savedStateHandle.selectedDayOrNull())

    private val initialRange = periodPreferences.timeRangeFor(PeriodRangePreferenceKey.MEDICATIONS)
    private val periodDriver = PeriodSelectionDriver(
        initialRange = initialRange,
        initialDate = initialDate ?: clock().toLocalDate(),
        initialWeekPeriodMode = periodPreferences.weekPeriodMode,
        onRangeSelected = { range -> periodPreferences.setTimeRangeFor(PeriodRangePreferenceKey.MEDICATIONS, range) },
    )
    private val _uiState = MutableStateFlow(
        MedicationsUiState(
            selectedRange = initialRange,
            selectedDate = periodDriver.selection.selectedDate,
            weekPeriodMode = periodPreferences.weekPeriodMode,
            betaNoticeSeen = preferences.betaNoticeSeen,
            remindersEnabled = reminders.enabled(),
            followUpEnabled = reminders.followUp(),
        ),
    )
    val uiState: StateFlow<MedicationsUiState> = _uiState.asStateFlow()
    private val loadCoordinator = LoadCoordinator()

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

    /** Back on screen: the day may have turned, and a dose may have come due. */
    fun resume() {
        periodDriver.resumeCurrentPeriod()?.let(::applySelection)
        load(quiet = true)
    }

    fun onBetaNoticeDismissed() {
        preferences.betaNoticeSeen = true
        _uiState.update { it.copy(betaNoticeSeen = true) }
    }

    /** Called once the notification permission is there: reminders that cannot show are not turned on. */
    fun setRemindersEnabled(enabled: Boolean) {
        reminders.setEnabled(enabled)
        _uiState.update { it.copy(remindersEnabled = enabled, lateReminders = if (enabled) it.lateReminders else 0) }
    }

    fun setFollowUpEnabled(enabled: Boolean) {
        reminders.setFollowUp(enabled)
        _uiState.update { it.copy(followUpEnabled = enabled) }
    }

    fun take(dose: MedicationDoseRow) = say(dose, DoseStatus.TAKEN)

    fun skip(dose: MedicationDoseRow) = say(dose, DoseStatus.SKIPPED)

    /** Takes back what was said of [dose]. The row stays, marked cleared, so another phone learns of it. */
    fun undo(dose: MedicationDoseRow) = say(dose, DoseStatus.CLEARED)

    /** Every dose of [group] nothing has been said of yet, as taken. One already taken or skipped is left alone. */
    fun takeAll(group: MedicationTimeGroup) {
        group.doses.filter { it.isOpen }.forEach(::take)
    }

    /**
     * A dose of a medication taken when needed, on the day shown. On today it is taken now; on a
     * day before, at this time of that day, since the screen has no better time to give it.
     */
    fun logAsNeeded(row: AsNeededRow) {
        val now = clock()
        val date = _uiState.value.selectedDate
        val takenAt = if (date == now.toLocalDate()) now else date.atTime(now.toLocalTime()).atZone(now.zone)
        write(
            DoseLog(
                medicationId = row.medicationId,
                slot = DoseSlot.unscheduledKey(newId()),
                date = date,
                status = DoseStatus.TAKEN,
                updatedAt = now.toInstant(),
                quantity = row.offeredQuantity,
                takenAt = takenAt.toInstant(),
                zoneOffsetSeconds = takenAt.offset.totalSeconds,
            ),
        )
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
                val display = withContext(dispatchers.default) {
                    MedicationsPresentationMapper.build(plans, logs, period, query.range, now.toLocalDateTime())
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

    private fun say(dose: MedicationDoseRow, status: DoseStatus) {
        val now = clock()
        val taken = status == DoseStatus.TAKEN
        write(
            DoseLog(
                medicationId = dose.medicationId,
                slot = dose.slotKey,
                date = dose.date,
                status = status,
                updatedAt = now.toInstant(),
                quantity = dose.quantity.takeIf { taken },
                takenAt = now.toInstant().takeIf { taken },
                zoneOffsetSeconds = now.offset.totalSeconds.takeIf { taken },
            ),
        )
    }

    /** The screen reads again when the repository announces the change. */
    private fun write(log: DoseLog) {
        viewModelScope.launch {
            runCatching { repository.log(log) }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _uiState.update { it.copy(error = failure.toScreenError(logTag = TAG)) }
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
