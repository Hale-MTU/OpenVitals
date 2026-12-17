package tech.mmarca.openvitals.healthconnect

import android.os.Build
import android.os.ext.SdkExtensions
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability

internal val LibrePodsHeartRatePermission = HealthPermission.getReadPermission(HeartRateRecord::class)
internal val LibrePodsHeartRateMaxAge: Duration = Duration.ofSeconds(20)
private val LibrePodsOrigin = DataOrigin("me.kavishdevar.librepods")

sealed interface LibrePodsHeartRateRead {
    val sample: HeartRateSample? get() = null
    val error: ScreenError.PermissionDenied? get() = null

    data class Sample(override val sample: HeartRateSample) : LibrePodsHeartRateRead
    data object PermissionDenied : LibrePodsHeartRateRead {
        override val error = ScreenError.PermissionDenied
    }
}

internal suspend fun HealthConnectManager.readLibrePodsHeartRateWithAccess(
    enabled: Boolean,
    read: suspend () -> HeartRateSample?,
): LibrePodsHeartRateRead? {
    if (!enabled) return null
    if (!hasPermission(LibrePodsHeartRatePermission)) return LibrePodsHeartRateRead.PermissionDenied
    if (!readsOtherAppsDataNow()) {
        return if (isBackgroundReadGrantMissing()) LibrePodsHeartRateRead.PermissionDenied else null
    }
    if (rateLimitRetryAfterMillis() > 0L) return null
    return read()?.let { LibrePodsHeartRateRead.Sample(it) }
}

internal suspend fun HealthConnectManager.missingLibrePodsHeartRatePermission(): String? = when {
    availability() != HealthConnectAvailability.AVAILABLE -> null
    !hasPermission(LibrePodsHeartRatePermission) -> LibrePodsHeartRatePermission
    isBackgroundReadGrantMissing() -> HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    else -> null
}

// The alpha.4 writer requires Android U extension 7 even on phones where LibrePods can already connect.
internal fun supportsLibrePodsHeartRateWrites(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 7

internal fun librePodsHeartRateRequest(since: Instant, now: Instant): ReadRecordsRequest<HeartRateRecord> =
    ReadRecordsRequest(
        recordType = HeartRateRecord::class,
        // alpha.4 starts the record one measurement interval before its one sample.
        timeRangeFilter = TimeRangeFilter.between(maxOf(since, now.minus(LibrePodsHeartRateMaxAge)).minusSeconds(1), now),
        dataOriginFilter = setOf(LibrePodsOrigin),
        ascendingOrder = false,
        pageSize = 64,
    )

internal fun newestLibrePodsHeartRate(records: List<HeartRateRecord>, since: Instant, now: Instant): HeartRateSample? {
    val expiryBoundary = now.minus(LibrePodsHeartRateMaxAge)
    return records.asSequence()
        .filter { it.metadata.dataOrigin == LibrePodsOrigin }
        .filter {
            val metadata = it.metadata
            // U ext 7–18 stores alpha.4's hearable as the default device, which still reads as null after an update.
            metadata.device?.type == Device.TYPE_HEARABLE ||
                (metadata.device == null && metadata.recordingMethod == Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED &&
                    metadata.clientRecordId == null)
        }
        .flatMap { it.samples.asSequence() }
        .filter { it.beatsPerMinute in 1L..300L && it.time >= since && it.time <= now && it.time > expiryBoundary }
        .maxByOrNull { it.time }
        ?.let { HeartRateSample(it.time, it.beatsPerMinute, LibrePodsOrigin.packageName) }
}
