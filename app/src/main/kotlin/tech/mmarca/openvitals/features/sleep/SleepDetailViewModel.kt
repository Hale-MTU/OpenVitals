package tech.mmarca.openvitals.features.sleep

import androidx.compose.runtime.Immutable
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import tech.mmarca.openvitals.core.performance.LoadCoordinator
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.openvitals.data.repository.contract.SleepNoteRepository
import tech.mmarca.openvitals.data.repository.contract.SleepRepository
import tech.mmarca.openvitals.domain.model.noteTextFor
import tech.mmarca.openvitals.navigation.SLEEP_DETAIL_ID_ARG
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

@Immutable
data class SleepDetailUiState(
    val isLoading: Boolean = true,
    val session: SleepData? = null,
    val error: ScreenError? = null,
    /** The user's note on the session, kept in the app; null when there is none. */
    val note: String? = null,
    val noteSaveFailed: Boolean = false,
    /** The sessions behind this one the user can edit and delete. Empty for another app's sleep. */
    val editableEntries: List<SleepData> = emptyList(),
    val isDeleting: Boolean = false,
    val deleteError: ScreenError? = null,
)

@HiltViewModel
class SleepDetailViewModel(
    private val repository: SleepRepository,
    private val sleepId: String,
    private val notes: SleepNoteRepository,
    private val mirrorSync: MirrorSync? = null,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

    @Inject
    constructor(
        repository: SleepRepository,
        notes: SleepNoteRepository,
        savedStateHandle: SavedStateHandle,
        mirrorSync: MirrorSync,
    ) : this(
        repository = repository,
        sleepId = savedStateHandle[SLEEP_DETAIL_ID_ARG] ?: "",
        notes = notes,
        mirrorSync = mirrorSync,
    )

    private val _uiState = MutableStateFlow(SleepDetailUiState())
    val uiState: StateFlow<SleepDetailUiState> = _uiState.asStateFlow()
    private val loadCoordinator = LoadCoordinator()

    init {
        load()
        // A note saved here, or one a sync brought, shows without a reload of the session.
        notes.changes().onEach { refreshNote() }.launchIn(viewModelScope)
        // The night written again by the app that recorded it reaches the copy: show it as it is now.
        mirrorSync?.dataChanged?.onEach { onResume() }?.launchIn(viewModelScope)
    }

    fun load() {
        if (sleepId.isBlank()) {
            _uiState.value = SleepDetailUiState(
                isLoading = false,
                error = ScreenError.MissingArgument,
            )
            return
        }

        loadCoordinator.launch(viewModelScope) load@{
            // A reload keeps the session on screen until the new one is here.
            _uiState.value = _uiState.value.copy(isLoading = _uiState.value.session == null, error = null)
            runCatching { repository.loadSleepSession(sleepId) }
                .onSuccess { session ->
                    if (!isCurrent) return@load
                    val note = session?.let { noteOf(it) }
                    val editableEntries = session?.let { editableEntriesOf(it) }.orEmpty()
                    if (!isCurrent) return@load
                    _uiState.value = SleepDetailUiState(
                        isLoading = false,
                        session = session,
                        error = if (session == null) ScreenError.NotFound else null,
                        note = note,
                        editableEntries = editableEntries,
                    )
                }
                .onFailure {
                    if (!isCurrent) return@load
                    _uiState.value = SleepDetailUiState(
                        isLoading = false,
                        error = it.toScreenError(),
                    )
                }
        }
    }

    /** Back on the screen, perhaps from the form that edits an entry. The first load is the constructor's. */
    fun onResume() {
        if (_uiState.value.session != null && !_uiState.value.isDeleting) load()
    }

    /** Deletes one of the editable entries. The session on screen is gone or another one by then, so the screen closes. */
    fun deleteEntry(id: String, onDeleted: () -> Unit) {
        val current = _uiState.value
        if (current.isDeleting || current.editableEntries.none { it.id == id }) return
        _uiState.value = current.copy(isDeleting = true, deleteError = null)
        viewModelScope.launch {
            runCatching { repository.deleteSleepEntry(id) }
                .onSuccess { onDeleted() }
                .onFailure { error ->
                    _uiState.value = _uiState.value.copy(isDeleting = false, deleteError = error.toScreenError())
                }
        }
    }

    /** Saves [text] as the session's note; a blank text removes it. */
    fun saveNote(text: String) {
        val session = _uiState.value.session ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(noteSaveFailed = false)
            try {
                notes.save(session.startTime, session.endTime, text, now())
                refreshNote()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(noteSaveFailed = true)
            }
        }
    }

    private suspend fun refreshNote() {
        val session = _uiState.value.session ?: return
        _uiState.value = _uiState.value.copy(note = noteOf(session))
    }

    /** Entries that cannot be looked up leave the session without its buttons, not the screen without the session. */
    private suspend fun editableEntriesOf(session: SleepData): List<SleepData> = try {
        repository.loadEditableSleepEntries(session)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    /** A missing note is no reason to fail the screen: the session shows without it. */
    private suspend fun noteOf(session: SleepData): String? = try {
        notes.notesBetween(session.startTime, maxOf(session.endTime, session.startTime.plusMillis(1))).noteTextFor(session)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
