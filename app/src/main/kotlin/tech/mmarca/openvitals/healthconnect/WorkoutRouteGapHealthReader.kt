package tech.mmarca.openvitals.healthconnect

import androidx.health.connect.client.records.ExerciseSessionRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.geo.WorkoutRouteGapChoice
import tech.mmarca.openvitals.core.geo.WorkoutRouteGapRecovery
import tech.mmarca.openvitals.core.geo.WorkoutRouteSnapshot
import tech.mmarca.openvitals.core.geo.withPauseAwareRouteMetrics
import tech.mmarca.openvitals.data.local.WorkoutRouteGapStore
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest

internal class WorkoutRouteGapHealthReader(
    private val support: HealthConnectReaderSupport,
    private val appPackageName: String,
    private val store: WorkoutRouteGapStore,
) {
    suspend fun recoveryOptions(id: String): WorkoutRouteGapRecovery? = withContext(Dispatchers.IO) {
        store.recoveryOptions(readOwnedWorkout(id))
    }

    suspend fun confirmRecovery(recovery: WorkoutRouteGapRecovery, choice: WorkoutRouteGapChoice) =
        withContext(Dispatchers.IO) {
            store.confirmRecovery(recovery, choice) { readOwnedWorkout(recovery.workoutId) }
        }

    private suspend fun readOwnedWorkout(id: String): ExerciseData = withStrictHealthConnectReads {
        checkNotNull(support.withNullableLogging("readWorkoutForRouteGapRecovery") {
            val record = support.client().readRecord(ExerciseSessionRecord::class, id).record
            record.requireOpenVitalsOrigin(appPackageName)
            check(record.metadata.id == id)
            record.toExerciseData(appPackageName = appPackageName)
        })
    }
}

/*
 * What the workout reader and writer ask of the saved route gaps. A reader built without a
 * store has none to apply and none to keep.
 */

/** The gaps saved for [workout]'s route; null when they cannot be trusted and the route is withheld. */
internal fun WorkoutRouteGapStore?.savedGaps(workout: ExerciseData): List<RouteGap>? =
    if (this == null) emptyList() else gapsForOrNull(workout)

internal fun WorkoutRouteGapStore?.withSavedRouteMetrics(workout: ExerciseData): WorkoutRouteSnapshot {
    val gaps = savedGaps(workout)
    val measured = if (gaps == null) workout.copy(route = ExerciseRouteData()) else workout.withPauseAwareRouteMetrics(routeGaps = gaps)
    return WorkoutRouteSnapshot(measured, gaps)
}

/** Files the gaps of new workouts under their client ids before the insert. Call off main. */
internal fun WorkoutRouteGapStore?.stage(requests: Map<String, ActivityWriteRequest>): Map<String, List<RouteGap>> {
    val gaps = requests.mapValues { it.value.routeGaps }.filterValues { it.isNotEmpty() }
    if (gaps.isNotEmpty()) checkNotNull(this).store(gaps)
    return gaps
}

/** Runs [write] for an edited route, and keeps its gaps once Health Connect has taken the route. */
internal suspend fun WorkoutRouteGapStore?.updatingRoute(
    clientId: String?,
    gaps: List<RouteGap>,
    write: suspend (gapsByClientId: Map<String, List<RouteGap>>) -> Unit,
) {
    val gapsByClientId = if (gaps.isEmpty()) emptyMap() else mapOf(checkNotNull(clientId) to gaps)
    if (clientId != null && this != null) {
        replaceAfterRouteUpdate(clientId, gaps, isRejected = { error ->
            error is IllegalArgumentException || error is SecurityException ||
                OversizedRouteShrinker.recordSizeOverrun(error) != null ||
                HealthConnectRateLimitBackoff.isRateLimitFailure(error)
        }) { write(gapsByClientId) }
    } else {
        check(gaps.isEmpty()) { "Missing workout route gap store." }
        write(gapsByClientId)
    }
}
