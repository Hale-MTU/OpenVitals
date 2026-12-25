package tech.mmarca.openvitals.features.manualentry.phonesensor

/**
 * One event of the phone's heart rate and SpO2 sensor, read through its phone's
 * [OximetryEventLayout], so nothing here depends on the model.
 */
data class PhoneOximetryReading(
    val spo2Percent: Int,
    val heartRateBpm: Int,
    val fingerOnSensor: Boolean = false,
    /** The sensor is in the state that drops what was gathered. */
    val isReset: Boolean = false,
    /** The sensor's algorithm has finished. */
    val isDone: Boolean = false,
    val hrvMillis: Int? = null,
    /** The event as it came, for the debug build's readout only. */
    val rawValues: List<Float> = emptyList(),
) {
    val hasHeartRate: Boolean
        get() = heartRateBpm in MinHeartRateBpm..MaxHeartRateBpm

    /** The sensor's final answer: done, with a heart rate and an SpO2 in range. */
    val isResult: Boolean
        get() = isDone && hasHeartRate && spo2Percent in MinSpo2Percent..MaxSpo2Percent
}

/** Where a measurement stands after a reading or a tick of the clock. */
internal sealed interface PhoneOximetryProgress {
    val isFinished: Boolean get() = false

    data object WaitingForFinger : PhoneOximetryProgress

    /** [spo2Percent] stays null: the sensor only gives it with its result. */
    data class Measuring(
        val fraction: Float,
        val heartRateBpm: Int?,
        val spo2Percent: Int?,
    ) : PhoneOximetryProgress

    data class Complete(
        val heartRateBpm: Int,
        val spo2Percent: Int,
        val hrvMillis: Int?,
    ) : PhoneOximetryProgress {
        override val isFinished: Boolean get() = true
    }

    /** No finger, or no result from the sensor in time. */
    data object NoReading : PhoneOximetryProgress {
        override val isFinished: Boolean get() = true
    }
}

/**
 * Turns the sensor's stream into one measurement. Measuring starts when a finger is on the
 * sensor, shows the live heart rate, and ends with the sensor's own result (its done state).
 * A done event before the sensor was seen measuring a finger is left over from an earlier
 * measurement and says nothing.
 * The phone's [OximetryTiming] says when a lifted finger starts over and when to give up. Times
 * are a monotonic clock's.
 */
internal class PhoneOximetrySession(
    startedAtMillis: Long,
    private val timing: OximetryTiming,
) {
    private var waitingSinceMillis: Long = startedAtMillis
    private var measuringSinceMillis: Long? = null
    private var lastFingerAtMillis: Long? = null
    private var latestHeartRateBpm: Int? = null
    private var finished: PhoneOximetryProgress? = null
    private var wasReset = false
    private var sawMeasuring = false

    fun onReading(reading: PhoneOximetryReading, nowMillis: Long): PhoneOximetryProgress {
        finished?.let { return it }
        // Entering this state drops what was gathered. Only the
        // change counts, and only a started measurement is dropped.
        val enteredReset = reading.isReset && !wasReset
        wasReset = reading.isReset
        if (enteredReset && measuringSinceMillis != null) {
            restart(nowMillis)
            return PhoneOximetryProgress.WaitingForFinger
        }
        if (reading.isDone && !sawMeasuring) return onTick(nowMillis)
        if (reading.fingerOnSensor && !reading.isDone) sawMeasuring = true
        if (reading.fingerOnSensor || reading.hasHeartRate) {
            if (measuringSinceMillis == null) measuringSinceMillis = nowMillis
            lastFingerAtMillis = nowMillis
        }
        if (reading.hasHeartRate) latestHeartRateBpm = reading.heartRateBpm
        if (reading.isResult) {
            return PhoneOximetryProgress.Complete(
                heartRateBpm = reading.heartRateBpm,
                spo2Percent = reading.spo2Percent,
                hrvMillis = reading.hrvMillis,
            ).also { finished = it }
        }
        return onTick(nowMillis)
    }

    fun onTick(nowMillis: Long): PhoneOximetryProgress {
        finished?.let { return it }
        val since = measuringSinceMillis
        if (since == null) {
            if (nowMillis - waitingSinceMillis >= timing.waitForFingerMillis) return giveUp()
            return PhoneOximetryProgress.WaitingForFinger
        }
        if (nowMillis - (lastFingerAtMillis ?: since) >= timing.fingerLostMillis) {
            restart(nowMillis)
            return PhoneOximetryProgress.WaitingForFinger
        }
        if (nowMillis - since >= timing.maxMeasureMillis) return giveUp()
        return PhoneOximetryProgress.Measuring(
            // The bar waits short of full until the sensor's result arrives.
            fraction = ((nowMillis - since).toFloat() / timing.expectedMeasureMillis).coerceIn(0f, MaxFractionBeforeResult),
            heartRateBpm = latestHeartRateBpm,
            spo2Percent = null,
        )
    }

    private fun giveUp(): PhoneOximetryProgress = PhoneOximetryProgress.NoReading.also { finished = it }

    private fun restart(nowMillis: Long) {
        waitingSinceMillis = nowMillis
        measuringSinceMillis = null
        lastFingerAtMillis = null
        latestHeartRateBpm = null
        sawMeasuring = false
    }
}

private const val MaxFractionBeforeResult = 0.95f

private const val MinHeartRateBpm = 30
private const val MaxHeartRateBpm = 220
private const val MinSpo2Percent = 70
private const val MaxSpo2Percent = 100
