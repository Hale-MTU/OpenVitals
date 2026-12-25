package tech.mmarca.openvitals.features.manualentry.phonesensor

/**
 * The phones whose own sensor OpenVitals can read, and what differs between them. The sensor is
 * the maker's, with no public contract, so a phone is listed only once its events were recorded
 * on the device: a phone that merely has a sensor of the same type is not supported.
 *
 * To add one, record a measurement (`adb shell dumpsys sensorservice` while the
 * sensor runs), add an entry with its [OximetryEventLayout], and test it on the recorded events.
 */
object SupportedPhones {
    val all: List<SupportedPhone> = listOf(
        SupportedPhone(
            name = "Infinix Note 60 Pro",
            models = setOf("Infinix X6878"),
            oximetry = OximetryProfile(
                sensorStringType = "android.sensor.oximetry",
                layout = OximetryEventLayout(
                    spo2Index = 0,
                    heartRateIndex = 1,
                    fingerIndex = 2,
                    fingerOnValue = 1,
                    liveStateIndex = 3,
                    liveStateResetValue = 2,
                    algorithmStateIndex = 4,
                    algorithmStateDoneValue = 4,
                    // Index 8 holds an HRV, but not known to be RMSSD, the only one Health Connect stores.
                    hrvIndex = null,
                ),
                // The phone's own countdown is 30 s (`ro.odm.tr_sensor.hr_spo2.timeoutmillis`).
                timing = OximetryTiming(expectedMeasureMillis = 30_000),
            ),
        ),
    )

    /** The phone with this `Build.MODEL`, or null when it is not supported. */
    fun find(model: String?): SupportedPhone? {
        val key = model?.let(::modelKey)?.takeIf { it.isNotEmpty() } ?: return null
        return all.firstOrNull { phone -> phone.models.any { modelKey(it) == key } }
    }

    /** Case and separators vary in how a model is written ("Infinix X6878", "Infinix-X6878"). */
    private fun modelKey(model: String): String = model.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
}

/** One phone: its market name, for the reader, and every `Build.MODEL` it is sold under. */
data class SupportedPhone(
    val name: String,
    val models: Set<String>,
    val oximetry: OximetryProfile,
)

/** How to find a phone's heart rate and SpO2 sensor, read its events, and pace a measurement. */
data class OximetryProfile(
    val sensorStringType: String,
    val layout: OximetryEventLayout,
    val timing: OximetryTiming,
)

/** Where each value sits in the sensor's event, and which values its states take. */
data class OximetryEventLayout(
    val spo2Index: Int,
    val heartRateIndex: Int,
    val fingerIndex: Int,
    val fingerOnValue: Int,
    val liveStateIndex: Int,
    /** Entering this live state drops what was gathered. */
    val liveStateResetValue: Int,
    val algorithmStateIndex: Int,
    val algorithmStateDoneValue: Int,
    /** Null for a phone that does not measure HRV, or whose HRV is not known to be RMSSD. */
    val hrvIndex: Int?,
) {
    /** A short event still counts, with what it lacks read as absent, if it has the two vitals. */
    fun parse(values: FloatArray): PhoneOximetryReading? {
        if (values.size <= maxOf(spo2Index, heartRateIndex)) return null
        return PhoneOximetryReading(
            spo2Percent = values[spo2Index].toInt(),
            heartRateBpm = values[heartRateIndex].toInt(),
            fingerOnSensor = values.getOrNull(fingerIndex)?.toInt() == fingerOnValue,
            isReset = values.getOrNull(liveStateIndex)?.toInt() == liveStateResetValue,
            isDone = values.getOrNull(algorithmStateIndex)?.toInt() == algorithmStateDoneValue,
            hrvMillis = hrvIndex?.let(values::getOrNull)?.toInt()?.takeIf { it in HealthConnectHrvMillis },
            rawValues = values.toList(),
        )
    }
}

/** How long a phone's measurement takes, and how long to wait for each part of it. */
data class OximetryTiming(
    /** Only paces the progress bar. */
    val expectedMeasureMillis: Long,
    val maxMeasureMillis: Long = 60_000,
    val waitForFingerMillis: Long = 60_000,
    val fingerLostMillis: Long = 5_000,
)

// Health Connect's own validation range for RMSSD.
private val HealthConnectHrvMillis = 1..200
