package tech.mmarca.openvitals.data.repository

import tech.mmarca.healthcalculations.model.ActivityProgressPoint
import tech.mmarca.healthcalculations.model.DailySteps
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The day's line, stretched to end at the day's totals.
 *
 * Today's line stops at now, and Health Connect gives it only the share so far of a record that
 * runs to midnight, so for an app that keeps today in one all-day record it ended far below the
 * figure above it. Each metric keeps its shape. Total calories stay as they are: the day's figure
 * is not in [DailySteps]. A null or empty [day] (a read that was refused) changes nothing.
 */
internal fun List<ActivityProgressPoint>.endingAt(day: DailySteps?): List<ActivityProgressPoint> {
    val last = lastOrNull() ?: return this
    if (day == null) return this
    val steps = scale(last.totalSteps, day.steps)
    val distance = scale(last.totalDistanceMeters, day.distanceMeters)
    val activeCalories = scale(last.totalActiveCaloriesKcal, day.activeCaloriesKcal)
    val pushes = scale(last.totalWheelchairPushes, day.wheelchairPushes)
    val floors = scale(last.totalFloorsClimbed, day.floorsClimbed)
    val elevation = scale(last.totalElevationGainedMeters, day.elevationGainedMeters)
    return map { point ->
        point.copy(
            totalSteps = (point.totalSteps * steps).roundToLong(),
            totalDistanceMeters = point.totalDistanceMeters?.times(distance),
            totalActiveCaloriesKcal = point.totalActiveCaloriesKcal?.times(activeCalories),
            totalWheelchairPushes = point.totalWheelchairPushes?.times(pushes)?.roundToLong(),
            totalFloorsClimbed = point.totalFloorsClimbed?.times(floors)?.roundToInt(),
            totalElevationGainedMeters = point.totalElevationGainedMeters?.times(elevation),
        )
    }
}

/** What takes a line that ends at [reached] to [total]; 1 when either is missing or nothing. */
private fun scale(reached: Number?, total: Number?): Double {
    val from = reached?.toDouble() ?: return 1.0
    val to = total?.toDouble() ?: return 1.0
    return if (from > 0.0 && to > 0.0) to / from else 1.0
}
