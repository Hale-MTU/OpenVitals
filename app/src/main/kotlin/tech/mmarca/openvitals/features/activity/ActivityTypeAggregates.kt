package tech.mmarca.openvitals.features.activity

import androidx.compose.runtime.Immutable
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.movingDurationMs

@Immutable
data class ActivityTypeAggregate(
    val exerciseType: Int,
    val count: Int,
    val totalDistanceMeters: Double,
    val totalDurationMs: Long,
    val totalMovingDurationMs: Long,
    val averageMovingSpeedMetersPerSecond: Double?,
    val bestSpeedMetersPerSecond: Double?,
    /** Speed of the later half of the workouts against the earlier half, in percent; null under [TREND_MIN_WORKOUTS] with a speed. */
    val speedTrendPercent: Double? = null,
)

internal fun List<ExerciseData>.activityTypeAggregates(): List<ActivityTypeAggregate> =
    groupBy { it.exerciseType }
        .mapNotNull { (exerciseType, workouts) ->
            val count = workouts.size
            if (count == 0) return@mapNotNull null
            val totalDistanceMeters = workouts.sumOf { it.totalDistanceMeters?.takeIf { meters -> meters > 0.0 } ?: 0.0 }
            val totalDurationMs = workouts.sumOf { it.durationMs.coerceAtLeast(0L) }
            val totalMovingDurationMs = workouts.sumOf { it.movingDurationMs().coerceAtLeast(0L) }
            val averageMovingSpeedMetersPerSecond = totalDistanceMeters
                .takeIf { it > 0.0 }
                ?.let { distance ->
                    totalMovingDurationMs
                        .takeIf { it > 0L }
                        ?.let { durationMs -> distance / (durationMs / 1_000.0) }
                }
                ?.takeIf { it.isFinite() && it > 0.0 }
            val bestSpeedMetersPerSecond = workouts
                .mapNotNull { workout ->
                    listOfNotNull(
                        workout.averageSpeedMetersPerSecond?.takeIf { it.isFinite() && it > 0.0 },
                        workout.averageMovingSpeedMetersPerSecond(),
                    ).maxOrNull()
                }
                .maxOrNull()

            ActivityTypeAggregate(
                exerciseType = exerciseType,
                count = count,
                totalDistanceMeters = totalDistanceMeters,
                totalDurationMs = totalDurationMs,
                totalMovingDurationMs = totalMovingDurationMs,
                averageMovingSpeedMetersPerSecond = averageMovingSpeedMetersPerSecond,
                bestSpeedMetersPerSecond = bestSpeedMetersPerSecond,
                speedTrendPercent = speedTrendPercent(workouts),
            )
        }
        .sortedWith(
            compareByDescending<ActivityTypeAggregate> { it.totalDurationMs }
                .thenBy { it.exerciseType },
        )

internal const val TREND_MIN_WORKOUTS = 4

/**
 * How much faster the later half of [workouts] was than the earlier half, by the mean of each workout's own
 * moving speed, in percent (negative: slower). Null with fewer than [TREND_MIN_WORKOUTS] that have a speed.
 */
internal fun speedTrendPercent(workouts: List<ExerciseData>): Double? {
    val speeds = workouts.sortedBy { it.startTime }.mapNotNull { it.averageMovingSpeedMetersPerSecond()?.takeIf(Double::isFinite) }
    if (speeds.size < TREND_MIN_WORKOUTS) return null
    val half = speeds.size / 2
    val before = speeds.take(half).average()
    val after = speeds.takeLast(half).average()
    return ((after - before) / before * 100.0).takeIf { it.isFinite() }
}

private fun ExerciseData.averageMovingSpeedMetersPerSecond(): Double? {
    val distanceMeters = totalDistanceMeters?.takeIf { it > 0.0 } ?: return null
    val durationSeconds = movingDurationMs()
        .takeIf { it > 0L }
        ?.let { it / 1_000.0 }
        ?: return null
    return (distanceMeters / durationSeconds).takeIf { it.isFinite() && it > 0.0 }
}
