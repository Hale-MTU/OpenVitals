package tech.mmarca.openvitals.domain.model

import java.time.Instant

/**
 * One spot check from the phone's own heart rate and SpO2 sensor, the optical sensor some
 * phones carry on the back. [hrvMillis] is null when the phone gave none.
 */
data class PhoneSensorMeasurement(
    val time: Instant,
    val heartRateBpm: Int,
    val spo2Percent: Int,
    val hrvMillis: Int?,
)
