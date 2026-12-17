package tech.mmarca.openvitals.core.geo

import tech.mmarca.healthcalculations.model.ExerciseData

/** Gaps checked against this workout's route. Null means the route was withheld, not gap-free. */
data class WorkoutRouteSnapshot(val workout: ExerciseData, val routeGaps: List<RouteGap>?)
