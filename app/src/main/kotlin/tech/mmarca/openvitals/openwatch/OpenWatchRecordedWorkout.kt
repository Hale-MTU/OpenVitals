package tech.mmarca.openvitals.openwatch

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.openlink.OpenLinkConnection
import tech.mmarca.openlink.OpenLinkDevice
import tech.mmarca.openlink.OpenLinkRecordingMode
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingRequest
import tech.mmarca.openlink.OpenLinkRecordingState
import tech.mmarca.openlink.OpenLinkWorkoutSummary

/**
 * A workout a watch records for OpenVitals ([OpenLinkRecordingMode.RECORD]), as OpenWatch last
 * reported it. OpenVitals controls it and shows it; the watch records it and OpenWatch writes it
 * to Health Connect, so OpenVitals writes nothing for it: one recorder, one session.
 */
data class WatchWorkoutState(
    val sessionId: String,
    val deviceId: String,
    val exerciseType: Int,
    val startedAtMillis: Long,
    val phase: OpenLinkRecordingPhase,
    /** A code from OpenLink (`busy`, `not_connected`, `stopped_on_device`, ...); null without one. */
    val reason: String?,
    /** The workout's summary, the fuller of the ones reported; null until OpenWatch sends one. */
    val summary: OpenLinkWorkoutSummary?,
) {
    /** The workout runs, its sport has a route, and the watch gets no position: the user has to act on the watch. */
    val lacksGps: Boolean get() = !phase.isOver && reason == OpenLinkRecordingState.REASON_NO_GPS
}

/** The device that can record [exerciseType] for the user now, if any: connected, and it lists the type. */
internal fun recordingDeviceFor(devices: List<OpenLinkDevice>, exerciseType: Int): OpenLinkDevice? =
    devices.firstOrNull {
        it.supportsRecording && it.connection == OpenLinkConnection.CONNECTED && exerciseType in it.exerciseTypes
    }

/**
 * What a report from OpenWatch makes of the workout held; the same state when it is for another
 * session. A later report without a summary does not drop the one held.
 */
internal fun WatchWorkoutState.after(report: OpenLinkRecordingState): WatchWorkoutState =
    if (report.sessionId != sessionId) {
        this
    } else {
        copy(phase = report.phase, reason = report.reason, summary = report.summary ?: summary)
    }

@Singleton
class OpenWatchRecordedWorkout @Inject constructor(
    @ApplicationContext context: Context,
    private val link: OpenWatchLink,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<WatchWorkoutState?>(null)

    /** The workout held, running or just ended; null for none. */
    val state: StateFlow<WatchWorkoutState?> = _state.asStateFlow()

    /** The watches and scale OpenWatch reports, for the start screen's offer. */
    val devices: StateFlow<List<OpenLinkDevice>> = link.devices

    init {
        scope.launch { link.recordingStates.collect(::onReport) }
        restore()
    }

    /** Asks the watch [deviceId] to record [exerciseType] now. */
    fun start(deviceId: String, exerciseType: Int, nowMillis: Long = System.currentTimeMillis()) {
        if (_state.value?.phase?.isOver == false) return
        val held = WatchWorkoutState(
            sessionId = SESSION_PREFIX + nowMillis,
            deviceId = deviceId,
            exerciseType = exerciseType,
            startedAtMillis = nowMillis,
            phase = OpenLinkRecordingPhase.STARTING,
            reason = null,
            summary = null,
        )
        _state.value = held
        persist(held)
        send(held)
    }

    fun pause() = _state.value?.let { link.pauseRecording(it.sessionId) }

    fun resume() = _state.value?.let { link.resumeRecording(it.sessionId) }

    /** The stop is a request: the workout ends when OpenWatch reports it `STOPPED`, with its summary. */
    fun stop() = _state.value?.let { link.stopRecording(it.sessionId) }

    /** The user is done with an ended workout: its card goes away. */
    fun dismiss() {
        if (_state.value?.phase?.isOver != true) return
        _state.value = null
        clearPersisted()
    }

    private fun onReport(report: OpenLinkRecordingState) {
        val held = _state.value ?: return
        val next = held.after(report)
        if (next == held) return
        _state.value = next
        if (next.phase.isOver) clearPersisted()
    }

    /**
     * After a restart of the app the host still holds the workout; a repeated start is answered
     * with the state it stands in, so the card comes back as it was.
     */
    private fun restore() {
        val session = prefs.getString(KEY_SESSION, null) ?: return
        val held = WatchWorkoutState(
            sessionId = session,
            deviceId = prefs.getString(KEY_DEVICE, null) ?: return clearPersisted(),
            exerciseType = prefs.getInt(KEY_TYPE, 0),
            startedAtMillis = prefs.getLong(KEY_STARTED_AT, 0L),
            phase = OpenLinkRecordingPhase.STARTING,
            reason = null,
            summary = null,
        )
        _state.value = held
        send(held)
    }

    private fun send(held: WatchWorkoutState) = link.startRecording(
        OpenLinkRecordingRequest(
            sessionId = held.sessionId,
            exerciseType = held.exerciseType,
            startedAtMillis = held.startedAtMillis,
            deviceId = held.deviceId,
            mode = OpenLinkRecordingMode.RECORD,
        ),
    )

    private fun persist(held: WatchWorkoutState) = prefs.edit {
        putString(KEY_SESSION, held.sessionId)
        putString(KEY_DEVICE, held.deviceId)
        putInt(KEY_TYPE, held.exerciseType)
        putLong(KEY_STARTED_AT, held.startedAtMillis)
    }

    private fun clearPersisted() = prefs.edit {
        remove(KEY_SESSION)
        remove(KEY_DEVICE)
        remove(KEY_TYPE)
        remove(KEY_STARTED_AT)
    }

    private companion object {
        const val PREFS = "openwatch_link"
        const val SESSION_PREFIX = "openvitals-watch-"
        const val KEY_SESSION = "watch_workout_session"
        const val KEY_DEVICE = "watch_workout_device"
        const val KEY_TYPE = "watch_workout_type"
        const val KEY_STARTED_AT = "watch_workout_started_at"
    }
}
