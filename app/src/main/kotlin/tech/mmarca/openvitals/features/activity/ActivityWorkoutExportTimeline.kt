package tech.mmarca.openvitals.features.activity

import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Duration
import java.time.Instant
import java.util.TreeMap
import kotlin.math.roundToLong
import tech.mmarca.healthcalculations.insights.toContinuousRouteSegments
import tech.mmarca.healthcalculations.model.ActivityCadenceKind
import tech.mmarca.healthcalculations.model.ActivityCadenceSample
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.openvitals.core.geo.RouteProgress
import tech.mmarca.openvitals.domain.model.PowerSample
import tech.mmarca.openvitals.ui.components.SessionAxis
import tech.mmarca.openvitals.ui.components.SessionPause

/** The per-sample series the detail screen read for a workout, as the exports take them. */
internal data class ActivityWorkoutSeries(
    val heartRate: List<HeartRateSample> = emptyList(),
    val speed: List<SpeedSample> = emptyList(),
    val cadence: List<ActivityCadenceSample> = emptyList(),
    val power: List<PowerSample> = emptyList(),
)

/**
 * One second of an export: what each series recorded in it. Cadence is in
 * the workout's own unit, steps per minute or pedal rpm, see
 * [exportCadenceKind]. Position only on an export with the route; distance
 * along the route there, and what the speeds add up to without it.
 */
internal data class WorkoutExportPoint(
    val time: Instant,
    val heartRateBpm: Long? = null,
    val speedMetersPerSecond: Double? = null,
    val cadence: Double? = null,
    val powerWatts: Double? = null,
    val position: ExerciseRoutePoint? = null,
    val distanceMeters: Double? = null,
)

/**
 * Every series on one clock of whole seconds, the resolution of a FIT
 * record. Two samples of one series in a second: the later wins.
 * [routePoints] add position, and every second gets the distance covered
 * along them by then; without them the timeline has no location in it.
 * Neither a break in the route ([routeBreakIndexes]) nor a pause adds distance.
 */
internal fun ExerciseData.workoutExportTimeline(
    series: ActivityWorkoutSeries,
    routePoints: List<ExerciseRoutePoint> = emptyList(),
    routeBreakIndexes: List<Int> = emptyList(),
): List<WorkoutExportPoint> {
    val pauses = sessionAxis().pauses
    val points = TreeMap<Long, WorkoutExportPoint>()
    fun update(time: Instant, change: (WorkoutExportPoint) -> WorkoutExportPoint) {
        val second = time.epochSecond
        points[second] = change(points[second] ?: WorkoutExportPoint(Instant.ofEpochSecond(second)))
    }
    heartRateSamplesForExport(series.heartRate).forEach { sample ->
        update(sample.time) { it.copy(heartRateBpm = sample.beatsPerMinute) }
    }
    series.speed
        .filter { isInSession(it.time) && it.metersPerSecond.isFinite() && it.metersPerSecond >= 0.0 }
        .sortedBy { it.time }
        .forEach { sample -> update(sample.time) { it.copy(speedMetersPerSecond = sample.metersPerSecond) } }
    val cadenceKind = exportCadenceKind()
    series.cadence
        .filter { it.kind == cadenceKind && isInSession(it.time) && it.rate.isFinite() && it.rate >= 0.0 }
        .sortedBy { it.time }
        .forEach { sample -> update(sample.time) { it.copy(cadence = sample.rate) } }
    series.power
        .filter { isInSession(it.time) && it.watts.isFinite() && it.watts >= 0.0 }
        .sortedBy { it.time }
        .forEach { sample -> update(sample.time) { it.copy(powerWatts = sample.watts) } }
    routePoints.forEach { point -> update(point.time) { it.copy(position = point) } }
    if (routePoints.isEmpty()) return points.values.toList().withDistanceFromSpeed(pauses)
    val breaks = (routeBreakIndexes + routePoints.pauseBreakIndexes(pauses)).distinct().sorted()
    val legs = routePoints.toContinuousRouteSegments(breaks).mapNotNull { RouteProgress.of(it) }
    return points.values.map { point -> point.copy(distanceMeters = legs.sumOf { it.metersAt(point.time) }) }
}

/** The workout's moving time: the session without its pauses, as the session charts count it. */
internal fun ExerciseData.sessionAxis() = SessionAxis(startTime, endTime, segments.toSessionPauses())

/** Before the first fix after each pause, unless the track went on through it. */
internal fun List<ExerciseRoutePoint>.pauseBreakIndexes(pauses: List<SessionPause>): List<Int> =
    pauses.mapNotNull { pause ->
        val resumed = indexOfFirst { !it.time.isBefore(pause.end) }
        resumed.takeIf { it > 0 && this[it - 1].time.toEpochMilli() <= pause.start.toEpochMilli() }
    }

/**
 * The distance the speeds add up to, on every second from the first speed on, so a file
 * without a route agrees with its own speed. Without one a reader takes every record for
 * zero metres, and Golden Cheetah flags each speed as inconsistent with it (#444).
 */
private fun List<WorkoutExportPoint>.withDistanceFromSpeed(pauses: List<SessionPause>): List<WorkoutExportPoint> {
    // In whole seconds, as the points are.
    fun isPausedBetween(from: Instant, until: Instant) = pauses.any { pause ->
        pause.start.epochSecond >= from.epochSecond && pause.end.epochSecond <= until.epochSecond
    }
    var covered: Double? = null
    var lastSpeed: WorkoutExportPoint? = null
    return map { point ->
        val speed = point.speedMetersPerSecond
        if (speed != null) {
            val previous = lastSpeed
            val previousSpeed = previous?.speedMetersPerSecond
            covered = (covered ?: 0.0) + if (
                previous != null && previousSpeed != null && !isPausedBetween(previous.time, point.time)
            ) {
                (previousSpeed + speed) / 2.0 * Duration.between(previous.time, point.time).seconds
            } else {
                0.0
            }
            lastSpeed = point
        }
        point.copy(distanceMeters = covered)
    }
}

/**
 * The one cadence FIT and TCX can name for the sport: pedal rpm on a ride,
 * steps otherwise. Both importers decide it by sport the same way.
 */
internal fun ExerciseData.exportCadenceKind(): ActivityCadenceKind = when (exerciseType) {
    ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
    ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
    -> ActivityCadenceKind.CYCLING
    else -> ActivityCadenceKind.STEPS
}

/** The samples worth exporting: inside the session, ordered, inside `unsignedByte`. 0 bpm is a dropout. */
internal fun ExerciseData.heartRateSamplesForExport(
    heartRateSamples: List<HeartRateSample>,
): List<HeartRateSample> =
    heartRateSamples
        .filter { it.beatsPerMinute in 1..255 }
        .filter { isInSession(it.time) }
        .sortedBy { it.time }

/** The recorded average wins; a computed one only stands in when there is none. */
internal fun ExerciseData.averageHeartRateForExport(
    heartRateSamples: List<HeartRateSample>,
): Long? =
    averageHeartRateBpm
        ?: heartRateSamples
            .takeIf { it.isNotEmpty() }
            ?.map { it.beatsPerMinute }
            ?.average()
            ?.roundToLong()

/** The recorded average wins over the sampled one, as for heart rate. */
internal fun ExerciseData.averageSpeedForExport(timeline: List<WorkoutExportPoint>): Double? =
    averageSpeedMetersPerSecond
        ?: timeline.mapNotNull { it.speedMetersPerSecond }.takeIf { it.isNotEmpty() }?.average()

/** The recorded average wins over the sampled one, as for heart rate. */
internal fun ExerciseData.averagePowerForExport(timeline: List<WorkoutExportPoint>): Double? =
    averagePowerWatts
        ?: timeline.mapNotNull { it.powerWatts }.takeIf { it.isNotEmpty() }?.average()

/** In the unit of [exportCadenceKind]. The recorded average wins over the sampled one. */
internal fun ExerciseData.averageCadenceForExport(timeline: List<WorkoutExportPoint>): Double? {
    val recorded = when (exportCadenceKind()) {
        ActivityCadenceKind.CYCLING -> averageCyclingCadenceRpm
        ActivityCadenceKind.STEPS -> averageStepsCadenceRate
    }
    return recorded ?: timeline.mapNotNull { it.cadence }.takeIf { it.isNotEmpty() }?.average()
}

private fun ExerciseData.isInSession(time: Instant): Boolean =
    !time.isBefore(startTime) && !time.isAfter(endTime)
