package tech.mmarca.openvitals.features.medications

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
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
import tech.mmarca.openvitals.data.repository.contract.suppliesLeft
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseSlot
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.takenMoment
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

    /** The time it is now, to the minute: what a dose logged with a time of the user's choosing starts on. */
    fun timeNow(): LocalTime = clock().toLocalTime().truncatedTo(ChronoUnit.MINUTES)

    /**
     * When [dose] would stand as taken if it was at [time] on the clock, or null while that moment
     * is still ahead. A dose with a time it was due is placed by [takenMoment]; any other on its day.
     */
    fun takenAt(dose: MedicationDoseRow, time: LocalTime): ZonedDateTime? {
        val now = clock()
        val due = dose.time?.takeIf { dose.scheduled }?.let(dose.date::atTime)
        return (due?.let { takenMoment(it, time) } ?: dose.date.atTime(time)).atZone(now.zone).takeUnless { it.isAfter(now) }
    }

    /** [dose] as taken at [time] with [quantity], whatever was said of it before. Nothing is written for a moment still ahead. */
    fun takeAt(dose: MedicationDoseRow, time: LocalTime, quantity: Double) {
        val at = takenAt(dose, time) ?: return
        write(
            DoseLog(
                medicationId = dose.medicationId,
                slot = dose.slotKey,
                date = dose.date,
                status = DoseStatus.TAKEN,
                updatedAt = clock().toInstant(),
                quantity = quantity,
                takenAt = at.toInstant(),
                zoneOffsetSeconds = at.offset.totalSeconds,
            ),
        )
    }

    /** When a dose taken as needed at [time] on the day shown would be, or null while that is still ahead. */
    fun asNeededAt(time: LocalTime): ZonedDateTime? {
        val now = clock()
        return _uiState.value.selectedDate.atTime(time).atZone(now.zone).takeUnless { it.isAfter(now) }
    }

    fun isToday(date: LocalDate): Boolean = date == clock().toLocalDate()

    /**
     * A dose of a medication taken when needed, taken now. Only today's: on a day before, the
     * screen asks for the time and logs it with [logAsNeededAt].
     */
    fun logAsNeeded(row: AsNeededRow) {
        if (!isToday(_uiState.value.selectedDate)) return
        logAsNeeded(row, clock(), row.offeredQuantity)
    }

    /** A dose taken as needed at [time] on the day shown, with [quantity]. */
    fun logAsNeededAt(row: AsNeededRow, time: LocalTime, quantity: Double) {
        logAsNeeded(row, asNeededAt(time) ?: return, quantity)
    }

    private fun logAsNeeded(row: AsNeededRow, takenAt: ZonedDateTime, quantity: Double) {
        write(
            DoseLog(
                medicationId = row.medicationId,
                slot = DoseSlot.unscheduledKey(newId()),
                date = _uiState.value.selectedDate,
                status = DoseStatus.TAKEN,
                updatedAt = clock().toInstant(),
                quantity = quantity,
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

    private fun say(dose: MedicationDoseRow, status: DoseStatus) {
        val now = clock()
        val takenAt = if (status == DoseStatus.TAKEN) takenOnTap(dose, now) else null
        write(
            DoseLog(
                medicationId = dose.medicationId,
                slot = dose.slotKey,
                date = dose.date,
                status = status,
                updatedAt = now.toInstant(),
                quantity = dose.quantity.takeIf { takenAt != null },
                takenAt = takenAt?.toInstant(),
                zoneOffsetSeconds = takenAt?.offset?.totalSeconds,
            ),
        )
    }

    /**
     * When a dose marked taken with one tap was taken. Today's was taken now. One of an earlier
     * day, or one due before its medication was added, was taken when it was due: the tap only
     * says so later, and a supply counted since must not lose it.
     */
    private fun takenOnTap(dose: MedicationDoseRow, now: ZonedDateTime): ZonedDateTime {
        val due = dose.time?.takeIf { dose.scheduled }?.let(dose.date::atTime) ?: return now
        val afterTheFact = dose.standing == DoseStanding.EARLY || dose.date.isBefore(now.toLocalDate())
        return if (afterTheFact) due.atZone(now.zone) else now
    }

    /**
     * The screen reads again when the repository announces the change. What the dose holds goes to
     * nutrition after it, and still does when the screen closes in between.
     */
    private fun write(log: DoseLog) {
        viewModelScope.launch {
            runCatching { repository.log(log) }
                .onSuccess { withContext(NonCancellable) { doseNutrition.logged(log) } }
                .onFailure { failure ->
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
