package tech.mmarca.openvitals.features.activity

import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.movingDurationMs
import tech.mmarca.openvitals.core.presentation.DisplayValue
import tech.mmarca.openvitals.core.presentation.UnitFormatter

internal fun ExerciseData.averageSpeed(unitFormatter: UnitFormatter): DisplayValue? {
    val distanceMeters = totalDistanceMeters?.takeIf { it > 0.0 } ?: return null
    val movingDurationMs = movingDurationMs().takeIf { it > 0L } ?: return null
    return unitFormatter.averageSpeed(distanceMeters, movingDurationMs)
}

internal fun ExerciseData.averagePace(unitFormatter: UnitFormatter): DisplayValue? {
    val distanceMeters = totalDistanceMeters?.takeIf { it > 0.0 } ?: return null
    val movingDurationMs = movingDurationMs().takeIf { it > 0L } ?: return null
    return unitFormatter.averagePace(distanceMeters, movingDurationMs)
}

/** Whether this kind of workout is read by its pace (a run, a walk) rather than its speed (a ride). */
internal fun ExerciseData.readByPace(): Boolean =
    isMetricRelevant(ActivityDetailMetric.AVERAGE_PACE, exerciseType)

/** The pace where [readByPace], else the speed, both over moving time; null without a distance. */
internal fun ExerciseData.averagePaceOrSpeed(unitFormatter: UnitFormatter): DisplayValue? =
    if (readByPace()) averagePace(unitFormatter) else averageSpeed(unitFormatter)
