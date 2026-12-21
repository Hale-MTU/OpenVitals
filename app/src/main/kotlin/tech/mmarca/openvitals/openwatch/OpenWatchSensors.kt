package tech.mmarca.openvitals.openwatch

import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tech.mmarca.openlink.OpenLinkSampleType
import tech.mmarca.openvitals.domain.model.BleConnectionStatus
import tech.mmarca.openvitals.domain.model.BleDeviceConnectionStatus
import tech.mmarca.openvitals.domain.model.BleRecordingMetrics
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.model.BleSensorCapability

/**
 * The sensors a recording reads, all through OpenWatch over OpenLink: a strap's, a watch's or a
 * band's heart rate, a bike's power, crank cadence, speed and wheel distance, a foot pod's speed
 * and steps a minute. OpenVitals opens no link to a sensor itself; [OpenWatchLink] subscribes
 * while the setup screen [preview]s a workout and while one records, and hands each reading to
 * [accept].
 *
 * [metrics] is what the recording shows: each figure's newest reading at most [MaxAge] old. While
 * a recording runs each reading also goes into its samples, which [stopRecording] hands over. Of
 * two sources of one figure, the one that sent it first keeps it while it stays fresh; the heart
 * rate goes by [LiveHeartRates]' order.
 */
@Singleton
class OpenWatchSensors internal constructor(
    private val now: () -> Instant,
    private val scope: CoroutineScope,
) {
    @Inject
    constructor() : this(Instant::now, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private class Reading(val sourceId: String, val value: Double, val at: Instant)

    private class Source(val displayName: String, val capabilities: MutableSet<BleSensorCapability>, var lastAt: Instant)

    private val lock = Any()
    private val heartRates = LiveHeartRates()
    private val readings = mutableMapOf<OpenLinkSampleType, Reading>()
    private val sources = linkedMapOf<String, Source>()
    private var wheelMetres: Double? = null
    private var sampleBuffer = BleRecordingSampleBuffer()
    private var recordingActive = false
    private var ticker: Job? = null

    private val _metrics = MutableStateFlow(BleRecordingMetrics())
    val metrics: StateFlow<BleRecordingMetrics> = _metrics.asStateFlow()

    private val _preview = MutableStateFlow<Int?>(null)

    /** The exercise type the setup screen shows the sensors of, null while it shows none. */
    val preview: StateFlow<Int?> = _preview.asStateFlow()

    /** Shows the sensors a workout of [exerciseType] reads on the setup screen, before it records. */
    fun startPreview(exerciseType: Int) = synchronized(lock) {
        if (!recordingActive) _preview.value = exerciseType
    }

    fun stopPreview() = synchronized(lock) {
        if (recordingActive || _preview.value == null) return@synchronized
        _preview.value = null
        clearSources()
    }

    /** A recording starts: what comes from now on is its samples too. */
    fun startRecording() = synchronized(lock) {
        recordingActive = true
        _preview.value = null
        sampleBuffer = BleRecordingSampleBuffer()
        publish()
    }

    fun currentSampleBuffer(): BleRecordingSampleBuffer = synchronized(lock) { sampleBuffer }

    fun stopRecording(): BleRecordingSampleBuffer = synchronized(lock) {
        recordingActive = false
        clearSources()
        val buffer = sampleBuffer.trimmed()
        sampleBuffer = BleRecordingSampleBuffer()
        buffer
    }

    /**
     * A reading of [type] that [sourceId], named [displayName], measured [at]. [stored] when it is
     * in Health Connect already, so it is counted and not written again; [strap] when a chest strap
     * measured it.
     */
    fun accept(
        sourceId: String,
        displayName: String,
        type: OpenLinkSampleType,
        value: Double,
        at: Instant,
        stored: Boolean = false,
        strap: Boolean = false,
    ) = synchronized(lock) {
        val now = now()
        val source = sources.getOrPut(sourceId) { Source(displayName, mutableSetOf(), at) }
        if (at.isAfter(source.lastAt)) source.lastAt = at
        CAPABILITIES[type]?.let(source.capabilities::add)
        when (type) {
            OpenLinkSampleType.HEART_RATE -> {
                val bpm = value.toLong()
                val recordable = heartRates.accept(LiveHeartRate(sourceId, displayName, bpm, at, stored, strap), now)
                if (recordingActive && recordable) sampleBuffer = sampleBuffer.withHeartRateSample(at, bpm, stored)
            }
            OpenLinkSampleType.CYCLING_DISTANCE -> if (owns(type, sourceId, at, now)) {
                // A step since the source's last: the total since the first is what the recording counts.
                wheelMetres = (wheelMetres ?: 0.0) + value.coerceAtLeast(0.0)
            }
            OpenLinkSampleType.STEPS -> Unit
            else -> if (owns(type, sourceId, at, now)) {
                readings[type] = Reading(sourceId, value, at)
                if (recordingActive) sampleBuffer = sampleBuffer.withSample(type, value, at)
            }
        }
        publish()
        startTicker()
    }

    /** The sources went away (the session ended): their figures leave the metrics. */
    fun clearSources() = synchronized(lock) {
        heartRates.clear()
        readings.clear()
        sources.clear()
        wheelMetres = null
        publish()
    }

    /** Whether [sourceId] keeps [type]: it had it last, or no source's reading of it is fresh. */
    private fun owns(type: OpenLinkSampleType, sourceId: String, at: Instant, now: Instant): Boolean {
        val held = readings[type] ?: return true
        return held.sourceId == sourceId || !held.isFresh(now) || at.isBefore(held.at)
    }

    private fun Reading.isFresh(now: Instant): Boolean = Duration.between(at, now) <= MaxAge

    private fun BleRecordingSampleBuffer.withSample(type: OpenLinkSampleType, value: Double, at: Instant): BleRecordingSampleBuffer =
        when (type) {
            OpenLinkSampleType.POWER -> withPowerSample(at, value)
            OpenLinkSampleType.CYCLING_CADENCE -> withCyclingCadenceSample(at, value.toLong())
            OpenLinkSampleType.CYCLING_SPEED -> withSpeedSample(at, value, isRunning = false)
            OpenLinkSampleType.RUNNING_SPEED -> withSpeedSample(at, value, isRunning = true)
            OpenLinkSampleType.CADENCE -> withStepsCadenceSample(at, value.toLong())
            else -> this
        }

    private fun publish() {
        val now = now()
        fun fresh(type: OpenLinkSampleType) = readings[type]?.takeIf { it.isFresh(now) }?.value
        _metrics.value = BleRecordingMetrics(
            heartRateBpm = heartRates.shown(now)?.bpm,
            cyclingCadenceRpm = fresh(OpenLinkSampleType.CYCLING_CADENCE)?.toLong(),
            powerWatts = fresh(OpenLinkSampleType.POWER),
            cyclingSpeedMetersPerSecond = fresh(OpenLinkSampleType.CYCLING_SPEED),
            cyclingDistanceMeters = wheelMetres,
            runningSpeedMetersPerSecond = fresh(OpenLinkSampleType.RUNNING_SPEED),
            runningCadenceRpm = fresh(OpenLinkSampleType.CADENCE)?.toLong(),
            deviceStatuses = sources.map { (id, source) ->
                BleDeviceConnectionStatus(
                    deviceId = id,
                    displayName = source.displayName,
                    address = id,
                    status = if (Duration.between(source.lastAt, now) <= MaxAge) BleConnectionStatus.CONNECTED else BleConnectionStatus.RECONNECTING,
                    capabilities = source.capabilities.toSet(),
                )
            },
        )
    }

    /** Ages the figures once a second while a source holds any: none may come after its last. */
    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                delay(TICK_MILLIS)
                val holding = synchronized(lock) {
                    publish()
                    sources.isNotEmpty()
                }
                if (!holding) break
            }
        }
    }

    private companion object {
        /** A source streams about once a second; past this its figure is no longer the wearer's. */
        val MaxAge: Duration = Duration.ofSeconds(10)

        const val TICK_MILLIS = 1_000L

        /** What a source that streams a type can do, as the recording's sensor card lists it. */
        val CAPABILITIES = mapOf(
            OpenLinkSampleType.HEART_RATE to BleSensorCapability.HEART_RATE,
            OpenLinkSampleType.POWER to BleSensorCapability.CYCLING_POWER,
            OpenLinkSampleType.CYCLING_CADENCE to BleSensorCapability.CYCLING_CADENCE,
            OpenLinkSampleType.CYCLING_SPEED to BleSensorCapability.CYCLING_SPEED_DISTANCE,
            OpenLinkSampleType.CYCLING_DISTANCE to BleSensorCapability.CYCLING_SPEED_DISTANCE,
            OpenLinkSampleType.RUNNING_SPEED to BleSensorCapability.RUNNING_SPEED_CADENCE,
            OpenLinkSampleType.CADENCE to BleSensorCapability.RUNNING_SPEED_CADENCE,
        )
    }
}

/** The types OpenWatch is asked for while a workout that reads [capabilities] is previewed or recorded. */
internal fun liveSampleTypes(capabilities: Set<BleSensorCapability>): Set<OpenLinkSampleType> = buildSet {
    capabilities.forEach { capability ->
        when (capability) {
            BleSensorCapability.HEART_RATE -> add(OpenLinkSampleType.HEART_RATE)
            BleSensorCapability.CYCLING_CADENCE -> add(OpenLinkSampleType.CYCLING_CADENCE)
            BleSensorCapability.CYCLING_POWER -> add(OpenLinkSampleType.POWER)
            BleSensorCapability.CYCLING_SPEED_DISTANCE -> {
                add(OpenLinkSampleType.CYCLING_SPEED)
                add(OpenLinkSampleType.CYCLING_DISTANCE)
            }
            BleSensorCapability.RUNNING_SPEED_CADENCE -> {
                add(OpenLinkSampleType.RUNNING_SPEED)
                add(OpenLinkSampleType.CADENCE)
            }
        }
    }
}
