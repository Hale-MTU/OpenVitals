package tech.mmarca.openvitals.features.manualentry.phonesensor

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.VitalsRepository
import tech.mmarca.openvitals.domain.model.PhoneSensorMeasurement

enum class PhoneSensorPhase {
    UNAVAILABLE,
    IDLE,
    WAITING_FOR_FINGER,
    MEASURING,
    COMPLETE,
    NO_READING,
}

@Immutable
data class PhoneSensorMeasureUiState(
    val phase: PhoneSensorPhase = PhoneSensorPhase.IDLE,
    val progress: Float = 0f,
    val liveHeartRateBpm: Int? = null,
    val liveSpo2Percent: Int? = null,
    val result: PhoneSensorMeasurement? = null,
    val writePermissions: Set<String> = emptySet(),
    val canWrite: Boolean = false,
    val isCheckingPermission: Boolean = true,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val writeError: ScreenError? = null,
    /** For the debug build's readout: events since start, and the last one as it came. */
    val sensorEventCount: Int = 0,
    val lastRawValues: List<Float> = emptyList(),
) {
    val isRunning: Boolean
        get() = phase == PhoneSensorPhase.WAITING_FOR_FINGER || phase == PhoneSensorPhase.MEASURING
}

/** One spot check at a time: start lights the sensor, a finished or stopped measurement turns it off. */
@HiltViewModel
class PhoneSensorMeasureViewModel internal constructor(
    private val repository: VitalsRepository,
    private val sensor: PhoneVitalsSensor,
    private val monotonicMillis: () -> Long,
) : ViewModel() {
    @Inject
    constructor(repository: VitalsRepository, sensor: PhoneVitalsSensor) :
        this(repository, sensor, SystemClock::elapsedRealtime)

    private val _uiState = MutableStateFlow(
        PhoneSensorMeasureUiState(
            phase = if (sensor.isAvailable) PhoneSensorPhase.IDLE else PhoneSensorPhase.UNAVAILABLE,
        ),
    )
    val uiState: StateFlow<PhoneSensorMeasureUiState> = _uiState.asStateFlow()

    private var measureJob: Job? = null

    fun refreshPermission() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingPermission = true) }
            val canWrite = runCatching { repository.hasPhoneSensorWritePermission() }.getOrDefault(false)
            _uiState.update {
                it.copy(
                    isCheckingPermission = false,
                    writePermissions = repository.phoneSensorWritePermissions,
                    canWrite = canWrite,
                )
            }
        }
    }

    fun start() {
        val timing = sensor.timing?.takeIf { sensor.isAvailable } ?: return
        measureJob?.cancel()
        _uiState.update {
            it.copy(
                phase = PhoneSensorPhase.WAITING_FOR_FINGER,
                progress = 0f,
                liveHeartRateBpm = null,
                liveSpo2Percent = null,
                result = null,
                isSaved = false,
                writeError = null,
                sensorEventCount = 0,
                lastRawValues = emptyList(),
            )
        }
        val session = PhoneOximetrySession(startedAtMillis = monotonicMillis(), timing = timing)
        measureJob = viewModelScope.launch {
            val ticks = flow<PhoneOximetryReading?> {
                while (true) {
                    delay(TickMillis)
                    emit(null)
                }
            }
            // Readings and ticks meet here, so the session is only ever touched from this one collector.
            try {
                merge(sensor.readings(), ticks)
                    .map { reading ->
                        if (reading == null) {
                            session.onTick(monotonicMillis())
                        } else {
                            _uiState.update {
                                it.copy(sensorEventCount = it.sensorEventCount + 1, lastRawValues = reading.rawValues)
                            }
                            session.onReading(reading, monotonicMillis())
                        }
                    }
                    .onEach(::show)
                    .first { it.isFinished }
            } finally {
                // Structure only: how many events came and how wide they were, never a value.
                val state = _uiState.value
                Log.i(TAG, "Phone sensor measurement ended: events=${state.sensorEventCount} valuesPerEvent=${state.lastRawValues.size}")
            }
        }
    }

    /** Stops a running measurement and turns the sensor off. A finished result stays. */
    fun stop() {
        measureJob?.cancel()
        measureJob = null
        _uiState.update { state ->
            if (state.isRunning) state.copy(phase = PhoneSensorPhase.IDLE, progress = 0f) else state
        }
    }

    fun save() {
        val current = _uiState.value
        val result = current.result ?: return
        if (current.isSaving || current.isSaved) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, writeError = null) }
            runCatching { repository.writePhoneSensorMeasurement(result) }
                .onSuccess { _uiState.update { it.copy(isSaving = false, isSaved = true) } }
                .onFailure { error -> _uiState.update { it.copy(isSaving = false, writeError = error.toScreenError()) } }
        }
    }

    private fun show(progress: PhoneOximetryProgress) {
        _uiState.update { state ->
            when (progress) {
                PhoneOximetryProgress.WaitingForFinger -> state.copy(
                    phase = PhoneSensorPhase.WAITING_FOR_FINGER,
                    progress = 0f,
                    liveHeartRateBpm = null,
                    liveSpo2Percent = null,
                )
                is PhoneOximetryProgress.Measuring -> state.copy(
                    phase = PhoneSensorPhase.MEASURING,
                    progress = progress.fraction,
                    liveHeartRateBpm = progress.heartRateBpm,
                    liveSpo2Percent = progress.spo2Percent,
                )
                is PhoneOximetryProgress.Complete -> state.copy(
                    phase = PhoneSensorPhase.COMPLETE,
                    progress = 1f,
                    result = PhoneSensorMeasurement(
                        time = Instant.now(),
                        heartRateBpm = progress.heartRateBpm,
                        spo2Percent = progress.spo2Percent,
                        hrvMillis = progress.hrvMillis,
                    ),
                )
                PhoneOximetryProgress.NoReading -> state.copy(phase = PhoneSensorPhase.NO_READING, progress = 0f)
            }
        }
    }
}

private const val TickMillis = 1_000L
private const val TAG = "PhoneSensorMeasure"
