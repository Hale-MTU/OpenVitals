package tech.mmarca.openvitals.features.activity

import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.withSampleBackfilledMetrics
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.data.repository.contract.HeartRepository
import tech.mmarca.openvitals.healthconnect.withStrictHealthConnectReads

/**
 * A recorded workout as the FIT file "Save as FIT" writes, without a screen: for the data
 * sharing API, so another app gets the same file the user would save by hand.
 *
 * The reads are not softened here. Under `withStrictHealthConnectReads` a failed read throws,
 * and the caller refuses rather than hand out a file with a series missing.
 */
@Singleton
internal class ActivityWorkoutFitFile @Inject constructor(
    private val activityRepository: ActivityRepository,
    private val heartRepository: HeartRepository,
    private val dispatchers: DispatcherProvider,
) {
    suspend fun series(workout: ExerciseData) = ActivityWorkoutSeries(
        heartRate = heartRepository.loadHeartRateSamples(workout.startTime, workout.endTime),
        speed = activityRepository.loadSpeedSamples(workout.startTime, workout.endTime),
        cadence = activityRepository.loadActivityCadenceSamples(workout.startTime, workout.endTime),
        power = activityRepository.loadPowerSamples(workout.startTime, workout.endTime),
    )

    /**
     * Writes the workout to [file] in any [format], for the bulk and the automatic export. Returns the
     * name a single export gives it, from the title and the start; null when no workout has this id
     * or [format] needs a route it does not have. A refused read throws.
     */
    suspend fun write(sessionId: String, format: WorkoutFileFormat, routeGapMeters: Int?, file: File): String? =
        withStrictHealthConnectReads {
            val workout = activityRepository.loadWorkout(sessionId)?.takeIf(format::supports)
                ?: return@withStrictHealthConnectReads null
            val series = if (format.needsSeries) series(workout) else ActivityWorkoutSeries()
            file.outputStream().use { format.write(workout, series, it, routeGapMeters) }
            workout.exportFileName(format.extension, fallbackName = "workout")
        }

    /**
     * The file's bytes, or null when no recorded workout has this id. [withRoute] adds the GPS
     * track when the workout has one that may be read; otherwise the file is the routeless one.
     */
    suspend fun bytes(sessionId: String, withRoute: Boolean): ByteArray? {
        val workout = activityRepository.loadWorkout(sessionId) ?: return null
        val series = series(workout)
        return withContext(dispatchers.default) {
            val backfilled = workout.withSampleBackfilledMetrics(
                heartRateSamples = series.heartRate,
                speedSamples = series.speed,
                cadenceSamples = series.cadence,
            )
            val hasRoute = backfilled.route.status == ExerciseRouteStatus.DATA && backfilled.route.points.isNotEmpty()
            ByteArrayOutputStream().also { output ->
                writeActivityWorkoutExport(
                    workout = backfilled,
                    series = series,
                    format = if (withRoute && hasRoute) ActivityWorkoutExportFormat.FIT_WITH_ROUTE else ActivityWorkoutExportFormat.FIT,
                    output = output,
                )
            }.toByteArray()
        }
    }
}
