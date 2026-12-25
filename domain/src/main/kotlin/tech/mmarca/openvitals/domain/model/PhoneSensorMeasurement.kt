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

/** The records of one spot check, each under a clientRecordId of its own. */
enum class PhoneSensorRecord(internal val token: String) {
    HEART_RATE("heart_rate"),
    SPO2("spo2"),
    HRV("hrv"),
}

private const val PhoneSensorIdPrefix = "openvitals_phonesensor_"

/** Keyed on the measurement's instant, so a retried save replaces its records instead of duplicating them. */
fun PhoneSensorMeasurement.clientRecordId(record: PhoneSensorRecord): String =
    "$PhoneSensorIdPrefix${record.token}_${time.toEpochMilli()}"

/** The clientRecordId of the heart rate measured with the SpO2 record [spo2ClientRecordId]; null when that is no spot check's. */
fun phoneSensorHeartRateClientRecordId(spo2ClientRecordId: String?): String? {
    val prefix = "$PhoneSensorIdPrefix${PhoneSensorRecord.SPO2.token}_"
    if (spo2ClientRecordId?.startsWith(prefix) != true) return null
    return "$PhoneSensorIdPrefix${PhoneSensorRecord.HEART_RATE.token}_${spo2ClientRecordId.removePrefix(prefix)}"
}
