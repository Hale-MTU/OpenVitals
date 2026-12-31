package tech.mmarca.openvitals.openwatch

import java.time.LocalDate
import tech.mmarca.healthcalculations.insights.HeartRateZoneBasis
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openlink.OpenLinkDevice
import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openlink.OpenLinkRecordingFeature
import tech.mmarca.openlink.OpenLinkRecordingMode
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingRequest
import tech.mmarca.openlink.OpenLinkUnits
import tech.mmarca.openvitals.domain.preferences.UnitSystem

/**
 * What the app tells the watch at the start of a workout it records, so the watch's zones and units are
 * the ones this app shows: the user's maximum heart rate when the body profile has one, the zones from the
 * same basis the activity screens use, and the unit system.
 */
internal data class WatchRecordingProfile(
    val maxHeartRateBpm: Int?,
    val zoneBounds: List<Int>,
    val units: OpenLinkUnits,
)

internal fun watchRecordingProfile(
    profile: BodyProfile,
    unitSystem: UnitSystem,
    today: LocalDate = LocalDate.now(),
): WatchRecordingProfile {
    val explicitMax = profile.normalized(today).maxHeartRateBpm?.takeIf { it in OpenLinkLiveMetrics.HEART_RATE_RANGE }
    return WatchRecordingProfile(
        maxHeartRateBpm = explicitMax,
        zoneBounds = zoneBoundsFor(profile, today),
        units = if (unitSystem == UnitSystem.IMPERIAL) OpenLinkUnits.IMPERIAL else OpenLinkUnits.METRIC,
    )
}

/**
 * The lowest heart rate of each zone as the activity screens count them, or empty without a basis. The first
 * zone starts at 0 there; OpenLink takes 30 to 250 per bound, so it starts at the lowest heart rate a
 * workout can show. Bounds OpenLink would not take (not rising) are left out: the watch then uses the maximum.
 */
internal fun zoneBoundsFor(profile: BodyProfile, today: LocalDate = LocalDate.now()): List<Int> {
    val basis = HeartRateZoneBasis.of(profile, today) ?: return emptyList()
    val bounds = basis.boundsBpm.mapIndexed { index, bpm ->
        if (index == 0) bpm.coerceAtLeast(OpenLinkLiveMetrics.HEART_RATE_RANGE.first) else bpm
    }
    return OpenLinkRecordingRequest.validZoneBounds(bounds)
}

/** A start request for a workout the watch records, with the profile's figures where there are any. */
internal fun watchRecordingRequest(
    held: WatchWorkoutState,
    goal: String?,
    profile: WatchRecordingProfile,
): OpenLinkRecordingRequest = OpenLinkRecordingRequest(
    sessionId = held.sessionId,
    exerciseType = held.exerciseType,
    startedAtMillis = held.startedAtMillis,
    deviceId = held.deviceId,
    mode = OpenLinkRecordingMode.RECORD,
    goal = goal,
    maxHeartRateBpm = profile.maxHeartRateBpm,
    zoneBounds = profile.zoneBounds,
    units = profile.units,
)

/** The zone colour's index, 1 to 5. */
internal fun liveZone(metrics: OpenLinkLiveMetrics, zoneBounds: List<Int>): Int? =
    metrics.zone?.takeIf { it in 1..HeartRateZones.COUNT }
        ?: metrics.heartRateBpm?.let { hr -> HeartRateZones.zoneOf(hr.toLong(), zoneBounds)?.plus(1) }

/** What the live card shows. A figure the watch did not send is null; none is made up. */
internal data class WatchLiveState(
    val heartRateBpm: Int? = null,
    /** 1 to 5; null without a heart rate or a zone. */
    val zone: Int? = null,
    val elapsedSeconds: Int? = null,
    val distanceMeters: Int? = null,
    val speedMetersPerSecond: Double? = null,
    val altitudeMeters: Int? = null,
    /** The plan's step, 1 first; null without a plan. */
    val stepNumber: Int? = null,
    val stepRemainingSeconds: Int? = null,
    val lapCount: Int? = null,
    val paused: Boolean = false,
    /** True once any figure came; false: show "waiting for the watch". */
    val hasFigures: Boolean = false,
    /** The watch offered LAP: a lap button (the next step while a plan runs). */
    val canLap: Boolean = false,
    /** The watch reports live figures at all. */
    val reportsLive: Boolean = false,
) {
    val hasHeartRate: Boolean get() = heartRateBpm != null
}

internal fun OpenLinkDevice?.offers(feature: OpenLinkRecordingFeature): Boolean = this != null && feature in recordingFeatures

internal fun watchLiveState(
    metrics: OpenLinkLiveMetrics?,
    phase: OpenLinkRecordingPhase,
    device: OpenLinkDevice?,
    zoneBounds: List<Int>,
): WatchLiveState {
    val lapOffered = device.offers(OpenLinkRecordingFeature.LAP)
    val base = WatchLiveState(
        paused = phase == OpenLinkRecordingPhase.PAUSED,
        canLap = lapOffered && phase == OpenLinkRecordingPhase.RECORDING,
        reportsLive = device.offers(OpenLinkRecordingFeature.LIVE_METRICS),
    )
    if (metrics == null || metrics.isEmpty) return base
    return base.copy(
        heartRateBpm = metrics.heartRateBpm,
        zone = liveZone(metrics, zoneBounds),
        elapsedSeconds = metrics.elapsedSeconds,
        distanceMeters = metrics.distanceMeters,
        speedMetersPerSecond = metrics.speedDmPerSecond?.let { it / 10.0 },
        altitudeMeters = metrics.altitudeMeters,
        stepNumber = metrics.stepIndex?.plus(1),
        stepRemainingSeconds = metrics.stepRemainingSeconds,
        lapCount = metrics.lapCount,
        hasFigures = true,
    )
}
