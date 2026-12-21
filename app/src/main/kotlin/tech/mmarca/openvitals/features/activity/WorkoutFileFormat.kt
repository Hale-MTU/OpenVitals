package tech.mmarca.openvitals.features.activity

import java.io.OutputStream
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.withSampleBackfilledMetrics
import tech.mmarca.openvitals.R

internal enum class WorkoutFileFormat(
    val label: String,
    private val workout: ActivityWorkoutExportFormat? = null,
    private val route: ActivityRouteExportFormat? = null,
) {
    FIT("FIT", workout = ActivityWorkoutExportFormat.FIT),
    TCX("TCX", workout = ActivityWorkoutExportFormat.TCX),
    CSV("CSV", workout = ActivityWorkoutExportFormat.CSV),
    FIT_WITH_ROUTE("FIT", workout = ActivityWorkoutExportFormat.FIT_WITH_ROUTE),
    GPX("GPX", route = ActivityRouteExportFormat.GPX),
    KMZ("KMZ", route = ActivityRouteExportFormat.KMZ),
    ;

    val includesRoute: Boolean get() = route != null || workout == ActivityWorkoutExportFormat.FIT_WITH_ROUTE
    val labelRes: Int get() = if (includesRoute) {
        R.string.workout_export_with_route
    } else {
        R.string.workout_export_without_route
    }
    val extension: String get() = route?.extension ?: checkNotNull(workout).extension

    val needsSeries: Boolean get() = workout != null
    val mimeType: String get() = route?.mimeType ?: checkNotNull(workout).mimeType

    fun supports(data: ExerciseData) = !includesRoute ||
        data.route.status == ExerciseRouteStatus.DATA && data.route.points.isNotEmpty()

    fun write(workoutData: ExerciseData, series: ActivityWorkoutSeries, output: OutputStream, routeGapMeters: Int?) {
        if (route != null) {
            writeActivityRouteExport(workoutData, route, output, routeGapMeters)
        } else {
            val backfilled = workoutData.withSampleBackfilledMetrics(series.heartRate, series.speed, series.cadence)
            writeActivityWorkoutExport(backfilled, series, checkNotNull(workout), output)
        }
    }
}
