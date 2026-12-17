package tech.mmarca.openvitals.domain.preferences

import java.util.UUID

private val RecorderId = Regex("[a-f0-9]{32}")

fun newRecorderId(): String = UUID.randomUUID().toString().replace("-", "")
fun isRecorderId(value: String): Boolean = RecorderId.matches(value)
fun isRecorderName(value: String): Boolean = value == value.trim() && value.length in 1..60 &&
    value.none(Char::isISOControl) && value.encodeToByteArray().decodeToString() == value

enum class RecordingSportIcon { RUN, BIKE, WALK, FITNESS }
enum class RecordingSportColor { PRIMARY, SECONDARY, TERTIARY }

/** A workout keeps this original display and mapping even if the definition changes. */
data class RecordingSportSnapshot(
    val id: String,
    val title: String,
    val baseTypeId: String,
    val icon: RecordingSportIcon,
    val color: RecordingSportColor,
    val met: Double?,
    val gpsForOther: Boolean = false,
) {
    init {
        require(isRecorderId(id) && isRecorderName(title) && baseTypeId.matches(Regex("[a-z0-9_]{1,32}")))
        require(met == null || met in 1.0..30.0)
    }
}

/** Null inherits the general setting; zero explicitly disables a gap threshold. */
data class RecordingSamplingOverrides(
    val minDistanceMeters: Int? = null,
    val timeMillis: Int? = null,
    val accuracyMeters: Int? = null,
    val gapMeters: Int? = null,
    val smoothSpeed: Boolean = false,
) {
    init {
        with(ActivityRecordingPreferences) {
            require(minDistanceMeters == null || minDistanceMeters in 1..100)
            require(timeMillis == null || timeMillis in AllowedRecordingTimeIntervalMillis)
            require(accuracyMeters == null || accuracyMeters in AllowedGpsAccuracyMeters)
            require(gapMeters == null || gapMeters == 0 || gapMeters in AllowedRouteGapMeters)
        }
    }

    fun applyTo(general: ActivityRecordingPreferences): ActivityRecordingPreferences = general.copy(
        requiredGpsAccuracyMeters = accuracyMeters ?: general.requiredGpsAccuracyMeters,
        recordingTimeIntervalMillis = timeMillis ?: general.recordingTimeIntervalMillis,
        recordingDistanceIntervalMeters = minDistanceMeters ?: general.recordingDistanceIntervalMeters,
        routeGapMeters = if (gapMeters == null) general.routeGapMeters else gapMeters.takeUnless { it == 0 },
    )
}

data class NamedRecordingLayout(val id: String, val name: String, val layout: ActivityRecordingDashboardLayout) {
    init { require(isRecorderId(id) && isRecorderName(name)) }
}
