package tech.mmarca.openvitals.features.activity.autoexport

import java.io.OutputStream
import java.time.ZoneId
import tech.mmarca.healthcalculations.model.ActivityCadenceKind
import tech.mmarca.healthcalculations.model.ActivityCadenceSample
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.healthcalculations.model.withSampleBackfilledMetrics
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.domain.model.PowerSample
import tech.mmarca.openvitals.features.activity.ActivityRouteExportFormat
import tech.mmarca.openvitals.features.activity.ActivityWorkoutExportFormat
import tech.mmarca.openvitals.features.activity.ActivityWorkoutSeries
import tech.mmarca.openvitals.features.activity.writeActivityRouteExport
import tech.mmarca.openvitals.features.activity.writeActivityWorkoutExport

internal enum class WorkoutAutoExportFormat(
    val label: String,
    private val workout: ActivityWorkoutExportFormat? = null,
    private val route: ActivityRouteExportFormat? = null,
) {
    FIT("FIT", workout = ActivityWorkoutExportFormat.FIT),
    TCX("TCX", workout = ActivityWorkoutExportFormat.TCX),
    CSV("CSV", workout = ActivityWorkoutExportFormat.CSV),
    FIT_WITH_ROUTE("FIT", workout = ActivityWorkoutExportFormat.FIT_WITH_ROUTE),
    GPX("GPX", route = ActivityRouteExportFormat.GPX),
    KML("KML", route = ActivityRouteExportFormat.KML),
    KMZ("KMZ", route = ActivityRouteExportFormat.KMZ),
    ;

    val includesRoute: Boolean get() = route != null || workout == ActivityWorkoutExportFormat.FIT_WITH_ROUTE
    val labelRes: Int get() = if (includesRoute) {
        R.string.workout_auto_export_with_route
    } else {
        R.string.workout_auto_export_without_route
    }
    val extension: String get() = route?.extension ?: checkNotNull(workout).extension

    val needsSeries: Boolean get() = workout != null

    fun write(workoutData: ExerciseData, series: ActivityWorkoutSeries, output: OutputStream, hideEndpoints: Boolean) {
        if (route != null) {
            writeActivityRouteExport(workoutData, route, output, series.routeGaps, hideEndpoints)
        } else {
            val backfilled = workoutData.withSampleBackfilledMetrics(series.heartRate, series.speed, series.cadence)
            writeActivityWorkoutExport(backfilled, series, checkNotNull(workout), output, hideEndpoints)
        }
    }

    fun write(request: ActivityWriteRequest, source: String, output: OutputStream, hideEndpoints: Boolean = false) =
        write(request.autoExportWorkout(source, includesRoute), request.autoExportSeries(source), output, hideEndpoints)

}

internal fun shouldAutoExportRecording(
    wasRecordingDraft: Boolean,
    editRecordId: String?,
    request: ActivityWriteRequest,
): Boolean = wasRecordingDraft && editRecordId == null && request.isNativePhoneWorkout

// Use only the just-saved request. A later Health Connect read could pick up edits or another app's samples.
private fun ActivityWriteRequest.autoExportWorkout(source: String, includesRoute: Boolean): ExerciseData {
    val zone = ZoneId.systemDefault()
    return ExerciseData(
        id = "", // The writers do not use the Health Connect ID.
        exerciseType = exerciseType,
        title = title,
        notes = notes,
        startTime = startTime,
        endTime = endTime,
        startZoneOffset = zone.rules.getOffset(startTime),
        endZoneOffset = zone.rules.getOffset(endTime),
        durationMs = endTime.toEpochMilli() - startTime.toEpochMilli(),
        source = source,
        totalDistanceMeters = distanceMeters,
        elevationGainedMeters = elevationGainedMeters,
        totalCaloriesKcal = totalCaloriesKcal,
        activeCaloriesKcal = activeCaloriesKcal,
        steps = stepsCount,
        floorsClimbed = floorsClimbed?.toInt(),
        wheelchairPushes = wheelchairPushes?.toLong(),
        averagePowerWatts = bleSamples.powerSamples.takeIf { it.isNotEmpty() }?.map { it.watts }?.average(),
        // Health Connect uses explicit segments in preference to the separate GPS pause list.
        segments = if (exerciseSegments.isNotEmpty()) {
            exerciseSegments.filter { it.segmentType == EXERCISE_SEGMENT_TYPE_PAUSE }.map {
                ExerciseSegmentData(it.startTime, it.endTime, EXERCISE_SEGMENT_TYPE_PAUSE, 0)
            }
        } else {
            pauseIntervals.map { ExerciseSegmentData(it.startTime, it.endTime, EXERCISE_SEGMENT_TYPE_PAUSE, 0) }
        },
        route = if (includesRoute && routePoints.isNotEmpty()) {
            ExerciseRouteData(status = ExerciseRouteStatus.DATA, points = routePoints)
        } else {
            ExerciseRouteData()
        },
    )
}

private fun ActivityWriteRequest.autoExportSeries(source: String): ActivityWorkoutSeries = ActivityWorkoutSeries(
    routeGaps = routeGaps,
    power = bleSamples.powerSamples.map { PowerSample(it.time, it.watts) },
    heartRate = bleSamples.heartRateSamples.map { HeartRateSample(it.time, it.beatsPerMinute, source) },
    speed = bleSamples.speedSamples.map { SpeedSample(it.time, it.metersPerSecond, source) },
    cadence = bleSamples.cyclingCadenceSamples.map {
        ActivityCadenceSample(it.time, it.rpm.toDouble(), ActivityCadenceKind.CYCLING, source)
    } + bleSamples.stepsCadenceSamples.map {
        ActivityCadenceSample(it.time, it.stepsPerMinute.toDouble(), ActivityCadenceKind.STEPS, source)
    },
)
