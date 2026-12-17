package tech.mmarca.openvitals.features.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.geo.WorkoutRouteGapChoice
import tech.mmarca.openvitals.core.geo.WorkoutRouteGapRecovery
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.Spacing

internal data class WorkoutRouteGapRecoveryUiState(
    val open: Boolean = false,
    val working: Boolean = false,
    val options: WorkoutRouteGapRecovery? = null,
)

@HiltViewModel
internal class WorkoutRouteGapRecoveryViewModel @Inject constructor(
    private val repository: ActivityRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(WorkoutRouteGapRecoveryUiState())
    val state = _state.asStateFlow()

    fun open(id: String) {
        if (_state.value.working) return
        _state.value = WorkoutRouteGapRecoveryUiState(open = true, working = true)
        viewModelScope.launch {
            val options = runCatchingCancellable { repository.routeGapRecovery(id) }.getOrNull()
            _state.value = WorkoutRouteGapRecoveryUiState(open = true, options = options)
        }
    }

    fun confirm(choice: WorkoutRouteGapChoice, onRecovered: () -> Unit) {
        val current = _state.value
        val options = current.options ?: return
        if (current.working || choice !in options.choices) return
        _state.value = current.copy(working = true)
        viewModelScope.launch {
            runCatchingCancellable { repository.confirmRouteGapRecovery(options, choice) }
                .onSuccess {
                    _state.value = WorkoutRouteGapRecoveryUiState()
                    onRecovered()
                }
                .onFailure { _state.value = WorkoutRouteGapRecoveryUiState(open = true) }
        }
    }

    fun dismiss() {
        if (!_state.value.working) _state.value = WorkoutRouteGapRecoveryUiState()
    }
}

@Composable
internal fun WorkoutRouteGapRecoveryPrompt(
    workoutId: String,
    onRecovered: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: WorkoutRouteGapRecoveryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.activity_route_recover_unavailable))
        OpenVitalsOutlinedButton(onClick = { viewModel.open(workoutId) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.activity_route_recover_title))
        }
    }
    val dismiss: () -> Unit = {
        // The writer may have finished after this screen received its withheld snapshot.
        val reload = !state.working && state.options == null
        viewModel.dismiss()
        if (reload) onRecovered()
    }
    if (state.open) AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.activity_route_recover_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                val options = state.options
                when {
                    state.working -> CircularProgressIndicator()
                    options == null -> Text(stringResource(R.string.activity_route_recover_failed))
                    else -> {
                        if (WorkoutRouteGapChoice.WITHOUT_SAVED_BREAKS in options.choices) {
                            Text(stringResource(R.string.activity_route_recover_no_breaks_warning))
                        }
                        options.choices.forEach { choice ->
                            OpenVitalsOutlinedButton(
                                onClick = { viewModel.confirm(choice, onRecovered) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                val label = when (choice) {
                                    WorkoutRouteGapChoice.PREVIOUS -> R.string.activity_route_recover_previous
                                    WorkoutRouteGapChoice.ATTEMPTED -> R.string.activity_route_recover_attempted
                                    WorkoutRouteGapChoice.WITHOUT_SAVED_BREAKS -> R.string.activity_route_recover_no_breaks
                                }
                                Text(stringResource(label))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            OpenVitalsTextButton(onClick = dismiss, enabled = !state.working) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
