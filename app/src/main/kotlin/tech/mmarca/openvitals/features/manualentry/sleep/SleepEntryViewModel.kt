package tech.mmarca.openvitals.features.manualentry.sleep

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.SleepNoteRepository
import tech.mmarca.openvitals.data.repository.contract.SleepRepository
import tech.mmarca.openvitals.domain.model.SleepEntryTimes
import tech.mmarca.openvitals.domain.model.SleepWriteRequest
import tech.mmarca.openvitals.navigation.SLEEP_ENTRY_ID_ARG

enum class SleepEntryError {
    SAME_TIMES,
    NOT_OVER_YET,
    MISSING_WRITE_PERMISSION,
    WRITE_FAILED,
}

@Immutable
data class SleepEntryUiState(
    val times: SleepEntryTimes,
    /** The session the times make, for the form to show; null when they make none. */
    val session: SleepWriteRequest?,
    /** The record being edited; null when logging a new entry. */
    val editRecordId: String? = null,
    /** False until the edited record has filled the form, so a save cannot overwrite it with the defaults. */
    val isEditEntryLoaded: Boolean = false,
    val writePermissions: Set<String> = emptySet(),
    val canWrite: Boolean = false,
    val isCheckingPermission: Boolean = true,
    val isSavingEntry: Boolean = false,
    val saveCompleted: Boolean = false,
    val entryError: SleepEntryError? = null,
    val writeError: ScreenError? = null,
) {
    val fieldsEnabled: Boolean
        get() = !isSavingEntry && (editRecordId == null || isEditEntryLoaded)

    val canSave: Boolean
        get() = canWrite && !isCheckingPermission && fieldsEnabled
}

/**
 * One night or nap from typed times. Opened with a record id, the form edits that record instead.
 */
@HiltViewModel
class SleepEntryViewModel(
    private val repository: SleepRepository,
    private val sleepNotes: SleepNoteRepository,
    editRecordId: String?,
    private val now: () -> Instant,
    private val zone: () -> ZoneId,
) : ViewModel() {

    @Inject
    constructor(
        repository: SleepRepository,
        sleepNotes: SleepNoteRepository,
        savedStateHandle: SavedStateHandle,
    ) : this(
        repository = repository,
        sleepNotes = sleepNotes,
        editRecordId = savedStateHandle.get<String>(SLEEP_ENTRY_ID_ARG),
        now = Instant::now,
        zone = ZoneId::systemDefault,
    )

    private var editedEntry: SleepData? = null

    private val _uiState = MutableStateFlow(
        SleepEntryTimes.lastNight(now().atZone(zone())).let { times ->
            SleepEntryUiState(times = times, session = times.toRequest(zone()), editRecordId = editRecordId)
        },
    )
    val uiState: StateFlow<SleepEntryUiState> = _uiState.asStateFlow()

    init {
        refreshPermission()
        loadEditEntry()
    }

    fun refreshPermission() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isCheckingPermission = true)
            val canWrite = runCatching { repository.hasSleepWritePermission() }
            _uiState.value = _uiState.value.copy(
                isCheckingPermission = false,
                writePermissions = repository.sleepWritePermissions,
                canWrite = canWrite.getOrDefault(false),
            )
            canWrite.onFailure { error -> fail(SleepEntryError.WRITE_FAILED, error.toScreenError()) }
        }
    }

    fun updateWakeDate(date: LocalDate) = updateTimes(_uiState.value.times.copy(wakeDate = date))

    fun updateFellAsleep(time: LocalTime) = updateTimes(_uiState.value.times.copy(fellAsleep = time))

    fun updateWokeUp(time: LocalTime) = updateTimes(_uiState.value.times.copy(wokeUp = time))

    fun save() {
        val current = _uiState.value
        if (!current.fieldsEnabled) return
        if (!current.canWrite) {
            fail(SleepEntryError.MISSING_WRITE_PERMISSION)
            return
        }
        val request = current.times.toRequest(zone())
        if (request == null) {
            fail(SleepEntryError.SAME_TIMES)
            return
        }
        if (request.endTime.isAfter(now())) {
            fail(SleepEntryError.NOT_OVER_YET)
            return
        }

        _uiState.value = current.copy(isSavingEntry = true, entryError = null, writeError = null)
        viewModelScope.launch {
            runCatching {
                // Save means saved: a screen closed mid-write must not lose the record.
                withContext(NonCancellable) {
                    val edited = editedEntry
                    if (edited == null) {
                        repository.writeSleepEntry(request)
                    } else {
                        repository.updateSleepEntry(edited.id, request)
                        moveNote(edited, request)
                    }
                }
            }.onSuccess {
                _uiState.value = _uiState.value.copy(isSavingEntry = false, saveCompleted = true)
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(isSavingEntry = false)
                fail(SleepEntryError.WRITE_FAILED, error.toScreenError())
            }
        }
    }

    fun onSaveCompletedHandled() {
        _uiState.value = _uiState.value.copy(saveCompleted = false)
    }

    /** The sleep is saved by now, so a note that cannot follow it is not a failed save. */
    private suspend fun moveNote(from: SleepData, to: SleepWriteRequest) {
        runCatching { sleepNotes.move(from.startTime, from.endTime, to.startTime, to.endTime, now()) }
    }

    private fun loadEditEntry() {
        val recordId = _uiState.value.editRecordId ?: return
        viewModelScope.launch {
            runCatching { repository.loadEditableSleepEntry(recordId) }
                .onSuccess { entry ->
                    if (entry == null) {
                        fail(
                            SleepEntryError.WRITE_FAILED,
                            ScreenError.Text(R.string.screen_error_entry_not_editable),
                        )
                        return@onSuccess
                    }
                    editedEntry = entry
                    updateTimes(SleepEntryTimes.of(entry.startTime, entry.endTime, zone()))
                    _uiState.value = _uiState.value.copy(isEditEntryLoaded = true)
                }
                .onFailure { error -> fail(SleepEntryError.WRITE_FAILED, error.toScreenError()) }
        }
    }

    private fun updateTimes(times: SleepEntryTimes) {
        _uiState.value = _uiState.value.copy(
            times = times,
            session = times.toRequest(zone()),
            entryError = null,
            writeError = null,
        )
    }

    private fun fail(error: SleepEntryError, writeError: ScreenError? = null) {
        _uiState.value = _uiState.value.copy(entryError = error, writeError = writeError)
    }
}
