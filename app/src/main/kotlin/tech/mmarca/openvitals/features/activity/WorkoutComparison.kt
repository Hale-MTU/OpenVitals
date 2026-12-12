package tech.mmarca.openvitals.features.activity

import java.time.Duration
import java.time.Instant
import tech.mmarca.healthcalculations.model.ExerciseData

/** A figure of a workout that is compared with the usual one. */
internal enum class WorkoutFigure {
    DURATION,
    DISTANCE,
    SPEED,
    HEART_RATE,
    CALORIES,
}

/**
 * One figure of a workout beside the mean of the workouts like it before it. [change] is the
 * relative change, 0.05 for 5 % more. [better] is whether that is the direction a runner wants,
 * null where neither direction is better (a longer workout is not a better one).
 */
internal data class WorkoutDelta(
    val figure: WorkoutFigure,
    val value: Double,
    val usual: Double,
    val change: Double,
    val better: Boolean?,
)

/**
 * A workout compared with the usual one: the mean of the latest workouts of its type in the [WINDOW]
 * before it that are like it in size (see [isComparable]). Null with fewer than [MIN_WORKOUTS],
 * since a mean of one or two is the last workout, not the usual one.
 */
internal data class WorkoutComparison(
    val workouts: Int,
    val deltas: List<WorkoutDelta>,
) {
    companion object {
        val WINDOW: Duration = Duration.ofDays(90)
        const val MIN_WORKOUTS = 3

        /** A change smaller than this is not worth a word: heart rate and speed vary that much anyway. */
        const val NOISE = 0.02

        /** An earlier workout is like this one when its size is within these shares of this one's. */
        const val SIZE_LOW = 0.7
        const val SIZE_HIGH = 1.4
    }
}

/** A workout is sized by its distance, or by its duration where it has none. */
private fun ExerciseData.size(): Double = totalDistanceMeters?.takeIf { it > 0.0 } ?: durationMs.toDouble()

/** Whether [earlier] is another workout of this one's type, before it and inside the window: what a comparison reads in full. */
internal fun ExerciseData.isEarlierOfType(earlier: ExerciseData): Boolean {
    if (earlier.id == id || earlier.exerciseType != exerciseType) return false
    if (!earlier.startTime.isBefore(startTime)) return false
    return !earlier.startTime.isBefore(startTime.minus(WorkoutComparison.WINDOW))
}

/** Whether [earlier] is of this workout's type, before it, inside the window, and of a similar size. */
internal fun ExerciseData.isComparable(earlier: ExerciseData): Boolean {
    if (!isEarlierOfType(earlier)) return false
    // Distance against distance, time against time: a size is only comparable with its own kind.
    val bothDistance = (totalDistanceMeters ?: 0.0) > 0.0 && (earlier.totalDistanceMeters ?: 0.0) > 0.0
    val ours = if (bothDistance) totalDistanceMeters!! else durationMs.toDouble()
    val theirs = if (bothDistance) earlier.totalDistanceMeters!! else earlier.durationMs.toDouble()
    if (ours <= 0.0) return false
    val ratio = theirs / ours
    return ratio in WorkoutComparison.SIZE_LOW..WorkoutComparison.SIZE_HIGH
}

private fun ExerciseData.speed(): Double? =
    averageSpeedMetersPerSecond?.takeIf { it > 0.0 }
        ?: totalDistanceMeters?.takeIf { it > 0.0 && durationMs > 0L }?.let { it / (durationMs / 1000.0) }

private fun ExerciseData.figure(figure: WorkoutFigure): Double? = when (figure) {
    WorkoutFigure.DURATION -> durationMs.toDouble().takeIf { it > 0.0 }
    WorkoutFigure.DISTANCE -> totalDistanceMeters?.takeIf { it > 0.0 }
    WorkoutFigure.SPEED -> speed()
    WorkoutFigure.HEART_RATE -> averageHeartRateBpm?.toDouble()?.takeIf { it > 0.0 }
    WorkoutFigure.CALORIES -> totalCaloriesKcal?.takeIf { it > 0.0 }
}

/** Null when [earlier] holds fewer than [WorkoutComparison.MIN_WORKOUTS] workouts like [workout]. */
internal fun compareWithUsual(workout: ExerciseData, earlier: List<ExerciseData>): WorkoutComparison? {
    val like = earlier.filter(workout::isComparable)
    if (like.size < WorkoutComparison.MIN_WORKOUTS) return null
    // Duration and distance are what the workouts were matched on, so they are never a finding.
    val shown = WorkoutFigure.entries.filter { it != WorkoutFigure.DURATION && it != WorkoutFigure.DISTANCE }
    val changes = shown.mapNotNull { figure ->
        val value = workout.figure(figure) ?: return@mapNotNull null
        val usual = like.mapNotNull { it.figure(figure) }.takeIf { it.size >= WorkoutComparison.MIN_WORKOUTS }
            ?.average() ?: return@mapNotNull null
        WorkoutDelta(figure, value, usual, (value - usual) / usual, better = null)
    }
    val speedChange = changes.firstOrNull { it.figure == WorkoutFigure.SPEED }?.change
    val deltas = changes.map { delta ->
        val noticed = kotlin.math.abs(delta.change) >= WorkoutComparison.NOISE
        val better = when {
            !noticed -> null
            delta.figure == WorkoutFigure.SPEED -> delta.change > 0
            delta.figure == WorkoutFigure.HEART_RATE -> heartRateBetter(delta.change, speedChange)
            // A longer workout or more energy is not a better one.
            else -> null
        }
        delta.copy(better = better)
    }
    return deltas.takeIf { it.isNotEmpty() }?.let { WorkoutComparison(like.size, it) }
}

/**
 * A heart rate is only good or bad against the work done: lower at no lower speed is better, higher
 * at no higher speed is worse. Lower while slower, or higher while faster, is what the pace explains,
 * and without a speed it is just a number.
 */
private fun heartRateBetter(heartRateChange: Double, speedChange: Double?): Boolean? = when {
    speedChange == null -> null
    heartRateChange < 0 && speedChange > -WorkoutComparison.NOISE -> true
    heartRateChange > 0 && speedChange < WorkoutComparison.NOISE -> false
    else -> null
}

/** The start of the window before [workout], where the earlier workouts are read from. */
internal fun comparisonWindowStart(workout: ExerciseData): Instant = workout.startTime.minus(WorkoutComparison.WINDOW)
