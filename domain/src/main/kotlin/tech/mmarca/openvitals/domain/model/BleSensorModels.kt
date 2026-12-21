package tech.mmarca.openvitals.domain.model

import java.time.Instant

/**
 * What a recording reads from a sensor, all of it streamed through OpenWatch: a heart rate, a
 * bike's cadence, power, speed and wheel distance, a run's speed and cadence. The names are the
 * ones the sensors had when OpenVitals connected to them itself.
 */
enum class BleSensorCapability {
    HEART_RATE,
    CYCLING_CADENCE,
    CYCLING_POWER,
    CYCLING_SPEED_DISTANCE,
    RUNNING_SPEED_CADENCE,
}

enum class BleConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
}

/** A source of a recording's readings, as its sensor card lists it. */
data class BleDeviceConnectionStatus(
    val deviceId: String,
    val displayName: String,
    val address: String,
    val status: BleConnectionStatus,
    val capabilities: Set<BleSensorCapability>,
    val batteryPercent: Int? = null,
)

data class BleRecordingMetrics(
    val heartRateBpm: Long? = null,
    val cyclingCadenceRpm: Long? = null,
    val powerWatts: Double? = null,
    val cyclingSpeedMetersPerSecond: Double? = null,
    /** Wheel distance since the source's first reading. Starts again at 0 once the sources went away. */
    val cyclingDistanceMeters: Double? = null,
    val runningSpeedMetersPerSecond: Double? = null,
    val runningCadenceRpm: Long? = null,
    val deviceStatuses: List<BleDeviceConnectionStatus> = emptyList(),
)

data class BleHeartRateSample(
    val time: Instant,
    val beatsPerMinute: Long,
    /**
     * In Health Connect already as it came, streamed by OpenWatch: a strap's, which OpenWatch
     * writes, or earbuds', which their own app writes (LibrePods). It counts in the workout's
     * figures, and no copy is written.
     */
    val stored: Boolean = false,
)

data class BlePowerSample(
    val time: Instant,
    val watts: Double,
)

data class BleCyclingCadenceSample(
    val time: Instant,
    val rpm: Long,
)

data class BleSpeedSample(
    val time: Instant,
    val metersPerSecond: Double,
    val isRunning: Boolean,
)

data class BleStepsCadenceSample(
    val time: Instant,
    val stepsPerMinute: Long,
)

data class BleRecordingSampleBuffer(
    val heartRateSamples: List<BleHeartRateSample> = emptyList(),
    val powerSamples: List<BlePowerSample> = emptyList(),
    val cyclingCadenceSamples: List<BleCyclingCadenceSample> = emptyList(),
    val speedSamples: List<BleSpeedSample> = emptyList(),
    val stepsCadenceSamples: List<BleStepsCadenceSample> = emptyList(),
) {
    fun isEmpty(): Boolean =
        heartRateSamples.isEmpty() &&
            powerSamples.isEmpty() &&
            cyclingCadenceSamples.isEmpty() &&
            speedSamples.isEmpty() &&
            stepsCadenceSamples.isEmpty()

    /**
     * The span the samples cover, or null. The session must contain it:
     * Health Connect stacks out-of-bounds samples onto the closing instant.
     */
    fun firstSampleTime(): Instant? = sampleTimes().minOrNull()

    /** Every series without the samples taken before [start]. */
    fun from(start: Instant): BleRecordingSampleBuffer = copy(
        heartRateSamples = heartRateSamples.filterNot { it.time.isBefore(start) },
        powerSamples = powerSamples.filterNot { it.time.isBefore(start) },
        cyclingCadenceSamples = cyclingCadenceSamples.filterNot { it.time.isBefore(start) },
        speedSamples = speedSamples.filterNot { it.time.isBefore(start) },
        stepsCadenceSamples = stepsCadenceSamples.filterNot { it.time.isBefore(start) },
    )

    fun lastSampleTime(): Instant? = sampleTimes().maxOrNull()

    private fun sampleTimes(): List<Instant> =
        heartRateSamples.map { it.time } +
            powerSamples.map { it.time } +
            cyclingCadenceSamples.map { it.time } +
            speedSamples.map { it.time } +
            stepsCadenceSamples.map { it.time }

    fun averageHeartRateBpm(): Long? =
        heartRateSamples.takeIf { it.isNotEmpty() }?.map { it.beatsPerMinute }?.average()?.toLong()

    fun averagePowerWatts(): Double? =
        powerSamples.takeIf { it.isNotEmpty() }?.map { it.watts }?.average()

    /**
     * A stored sample comes late (OpenWatch reads it back from Health Connect), so it goes in at
     * its time, not at the end: every series stays in time order.
     */
    fun withHeartRateSample(time: Instant, bpm: Long, stored: Boolean = false): BleRecordingSampleBuffer {
        val sample = BleHeartRateSample(time, bpm, stored)
        val at = heartRateSamples.indexOfLast { !it.time.isAfter(time) } + 1
        return copy(heartRateSamples = heartRateSamples.subList(0, at) + sample + heartRateSamples.subList(at, heartRateSamples.size))
    }

    /** The heart rate a saved workout writes to Health Connect: what is not there already. */
    fun heartRateSamplesToWrite(): List<BleHeartRateSample> = heartRateSamples.filterNot { it.stored }

    fun withPowerSample(time: Instant, watts: Double): BleRecordingSampleBuffer =
        copy(powerSamples = powerSamples + BlePowerSample(time, watts))

    fun withCyclingCadenceSample(time: Instant, rpm: Long): BleRecordingSampleBuffer =
        copy(cyclingCadenceSamples = cyclingCadenceSamples + BleCyclingCadenceSample(time, rpm))

    fun withSpeedSample(time: Instant, metersPerSecond: Double, isRunning: Boolean): BleRecordingSampleBuffer =
        copy(speedSamples = speedSamples + BleSpeedSample(time, metersPerSecond, isRunning))

    fun withStepsCadenceSample(time: Instant, stepsPerMinute: Long): BleRecordingSampleBuffer =
        copy(stepsCadenceSamples = stepsCadenceSamples + BleStepsCadenceSample(time, stepsPerMinute))

    fun trimmed(maxSamplesPerSeries: Int = MaxSamplesPerSeries): BleRecordingSampleBuffer =
        copy(
            heartRateSamples = heartRateSamples.takeLast(maxSamplesPerSeries),
            powerSamples = powerSamples.takeLast(maxSamplesPerSeries),
            cyclingCadenceSamples = cyclingCadenceSamples.takeLast(maxSamplesPerSeries),
            speedSamples = speedSamples.takeLast(maxSamplesPerSeries),
            stepsCadenceSamples = stepsCadenceSamples.takeLast(maxSamplesPerSeries),
        )

    companion object {
        // About 6 hours at 1 Hz; a safety cap when finishing a recording.
        const val MaxSamplesPerSeries = 21_600
    }
}
