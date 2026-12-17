package tech.mmarca.openvitals.core.geo

/** Choices for one verified Health Connect route and the local evidence seen with it. */
data class WorkoutRouteGapRecovery(
    val workoutId: String,
    val clientId: String,
    val choices: List<WorkoutRouteGapChoice>,
    val verificationToken: String,
)

enum class WorkoutRouteGapChoice {
    PREVIOUS,
    ATTEMPTED,
    WITHOUT_SAVED_BREAKS,
}

class WorkoutRouteGapUnconfirmed(cause: Throwable? = null) :
    IllegalStateException("Workout route update is not confirmed. Review the route breaks.", cause)
