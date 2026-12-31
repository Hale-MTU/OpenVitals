package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.mmarca.openlink.OpenLinkDevice
import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openvitals.openwatch.OpenWatchRecordedWorkout
import tech.mmarca.openvitals.openwatch.WatchLiveState
import tech.mmarca.openvitals.openwatch.WatchWorkoutState
import tech.mmarca.openvitals.openwatch.recordingDeviceFor
import tech.mmarca.openvitals.openwatch.watchLiveState

/** The workout a watch records for OpenVitals, for the activity screen: its state, and the offer to start one. */
@HiltViewModel
class WatchWorkoutViewModel @Inject constructor(
    private val workout: OpenWatchRecordedWorkout,
) : ViewModel() {
    val state: StateFlow<WatchWorkoutState?> = workout.state
    val devices: StateFlow<List<OpenLinkDevice>> = workout.devices

    private val lastMetrics = MutableStateFlow<OpenLinkLiveMetrics?>(null)

    /**
     * The live figures of the workout held. The watch's figures are heard only while this is collected (the
     * screen collects it with its lifecycle), so a screen that is not shown costs nothing; the last figure is
     * kept for when it is shown again.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val live: StateFlow<WatchLiveState> = flow {
        coroutineScope {
            launch {
                state.map { it?.sessionId }.distinctUntilChanged().flatMapLatest { session ->
                    lastMetrics.value = null
                    if (session == null) emptyFlow() else workout.metrics(session)
                }.collect { lastMetrics.value = it }
            }
            val zoneBounds = workout.zoneBounds()
            emitAll(
                combine(state, devices, lastMetrics) { held, devices, metrics ->
                    watchLiveState(
                        metrics = metrics,
                        phase = held?.phase ?: OpenLinkRecordingPhase.STARTING,
                        device = held?.let { h -> devices.firstOrNull { it.id == h.deviceId } },
                        zoneBounds = zoneBounds,
                    )
                },
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), WatchLiveState())

    fun deviceFor(devices: List<OpenLinkDevice>, exerciseType: Int): OpenLinkDevice? = recordingDeviceFor(devices, exerciseType)

    fun start(deviceId: String, exerciseType: Int) = workout.start(deviceId, exerciseType)
    fun pause() = workout.pause()
    fun resume() = workout.resume()
    fun lap() = workout.lap()
    fun finish() = workout.stop()
    fun done() = workout.dismiss()
}
