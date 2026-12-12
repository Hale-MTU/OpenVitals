package tech.mmarca.openvitals.features.sleep

import androidx.compose.runtime.Immutable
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
)

@HiltViewModel
class SleepDetailViewModel(
    private val repository: SleepRepository,
    private val sleepId: String,
    private val notes: SleepNoteRepository,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

    @Inject
    constructor(
        repository: SleepRepository,
        notes: SleepNoteRepository,
        savedStateHandle: SavedStateHandle,
    ) : this(
        repository = repository,
        sleepId = savedStateHandle[SLEEP_DETAIL_ID_ARG] ?: "",
        notes = notes,
    )

    private val _uiState = MutableStateFlow(SleepDetailUiState())
    val uiState: StateFlow<SleepDetailUiState> = _uiState.asStateFlow()
    private val loadCoordinator = LoadCoordinator()

    init {
        load()
        // A note saved here, or one a sync brought, shows without a reload of the session.
        notes.changes().onEach { refreshNote() }.launchIn(viewModelScope)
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
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            runCatching { repository.loadSleepSession(sleepId) }
                .onSuccess { session ->
                    if (!isCurrent) return@load
                    val note = session?.let { noteOf(it) }
                    if (!isCurrent) return@load
                    _uiState.value = SleepDetailUiState(
                        isLoading = false,
                        session = session,
                        error = if (session == null) ScreenError.NotFound else null,
                        note = note,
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

    /** A missing note is no reason to fail the screen: the session shows without it. */
    private suspend fun noteOf(session: SleepData): String? = try {
        notes.notesBetween(session.startTime, maxOf(session.endTime, session.startTime.plusMillis(1))).noteTextFor(session)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
