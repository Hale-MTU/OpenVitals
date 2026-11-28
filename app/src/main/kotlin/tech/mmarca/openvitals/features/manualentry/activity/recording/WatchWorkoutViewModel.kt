package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.openlink.OpenLinkDevice
import tech.mmarca.openvitals.openwatch.OpenWatchRecordedWorkout
import tech.mmarca.openvitals.openwatch.WatchWorkoutState
import tech.mmarca.openvitals.openwatch.recordingDeviceFor

/** The workout a watch records for OpenVitals, for the activity screen: its state, and the offer to start one. */
@HiltViewModel
class WatchWorkoutViewModel @Inject constructor(
    private val workout: OpenWatchRecordedWorkout,
) : ViewModel() {
    val state: StateFlow<WatchWorkoutState?> = workout.state
    val devices: StateFlow<List<OpenLinkDevice>> = workout.devices

    fun deviceFor(devices: List<OpenLinkDevice>, exerciseType: Int): OpenLinkDevice? = recordingDeviceFor(devices, exerciseType)

    fun start(deviceId: String, exerciseType: Int) = workout.start(deviceId, exerciseType)
    fun pause() = workout.pause()
    fun resume() = workout.resume()
    fun finish() = workout.stop()
    fun done() = workout.dismiss()
}
