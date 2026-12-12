package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Instant
import java.time.ZoneId
import tech.mmarca.healthcalculations.insights.HeartRateZoneBasis
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.healthcalculations.preferences.BodyEnergyCalibration
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.data.repository.contract.HeartRepository
import tech.mmarca.openvitals.data.repository.contract.loadObservedMaxHeartRate

/** The zones a zone goal offers: the easy one and the steady one. */
private val GoalZones = listOf(2, 3)

/**
 * The goals the profile allows ([RecordingGoalChoices]). The zones sit on the bounds a saved workout's heart rate
 * is placed on in its detail: the user's own limits when set, else the profile's basis with the year's observed
 * maximum and the day's resting rate. A read that fails leaves its figure out, as the detail does.
 */
internal suspend fun loadRecordingGoalChoices(
    profile: BodyProfile,
    calibration: BodyEnergyCalibration?,
    heartRepository: HeartRepository?,
    now: Instant,
    zone: ZoneId,
): RecordingGoalChoices {
    val normalized = calibration?.normalized()
    val manual = normalized?.manualZoneThresholdsBpm?.takeIf { normalized.useManualZones }
    val basis = if (manual != null) {
        null
    } else {
        HeartRateZoneBasis.of(
            profile,
            observedMaxBpm = heartRepository?.let { runCatchingCancellable { it.loadObservedMaxHeartRate(now) }.getOrNull()?.toInt() },
            nightRestingBpm = heartRepository?.let {
                runCatchingCancellable { it.loadRestingHeartRate(now.atZone(zone).toLocalDate()) }.getOrNull()?.toInt()
            },
        )
    }
    val lowerBounds = HeartRateZones.boundsOf(manual, basis)?.lowerBpm.orEmpty()
    val zones = GoalZones.mapNotNull { zoneNumber ->
        val lower = lowerBounds.getOrNull(zoneNumber - 1) ?: return@mapNotNull null
        val upper = lowerBounds.getOrNull(zoneNumber)?.minus(1) ?: return@mapNotNull null
        RecordingGoal.Zone(zoneNumber, lower, upper).takeIf { lower < upper }
    }
    return RecordingGoalChoices(zones = zones, calories = profile.weightKg != null)
}
