package tech.mmarca.openvitals.features.activity

import androidx.health.connect.client.records.ExerciseSegment
import java.io.OutputStream
import java.time.Duration
import java.time.Instant
import tech.mmarca.healthcalculations.insights.RouteElevation
import tech.mmarca.healthcalculations.insights.toContinuousRouteSegments
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.healthcalculations.model.withSampleBackfilledMetrics
import tech.mmarca.openvitals.core.geo.RouteProgress
import tech.mmarca.openvitals.ui.components.SessionAxis
import tech.mmarca.openvitals.ui.components.SessionPause

/** The stretch of a workout a trimmed export keeps, both moments included. */
internal data class WorkoutTrimRange(val start: Instant, val end: Instant)

/**
 * The scale the two ends are picked on: whole seconds of moving time, as the session charts count
 * it. A pause takes none of it, so an end that was moved never lands inside one.
 */
internal class WorkoutTrimTimeline(workout: ExerciseData) {
    private val axis = SessionAxis(workout.startTime, workout.endTime, workout.segments.toSessionPauses())

    val lastSecond: Int = (axis.durationMs / MillisPerSecond).toInt()

    /** An end left where it was is the workout's own, to the millisecond. */
    fun range(from: Int, until: Int) = WorkoutTrimRange(
        start = if (from <= 0) axis.start else timeAt(from, afterPause = true),
        end = if (until >= lastSecond) axis.end else timeAt(until, afterPause = false),
    )

    /** The moment [second] of moving time is reached. A pause begins there: [afterPause] is the moment it ends. */
    private fun timeAt(second: Int, afterPause: Boolean): Instant {
        var time = axis.start.plusSeconds(second.toLong())
        for (pause in axis.pauses) {
            if (time.isBefore(pause.start) || (!afterPause && time == pause.start)) break
            time = time.plus(Duration.between(pause.start, pause.end))
        }
        return time
    }
}

/**
 * Part of a workout, ready to preview and write. [workout] holds the kept route and only the
 * figures the kept data gives; [routeBreakIndexes] count into its points.
 */
internal class TrimmedWorkout(
    val workout: ExerciseData,
    val series: ActivityWorkoutSeries,
    val routeBreakIndexes: List<Int>,
    private val pauses: List<SessionPause>,
) {
    fun write(format: WorkoutFileFormat, output: OutputStream) {
        val points = workout.route.points
        when (format) {
            WorkoutFileFormat.FIT -> writeActivityWorkoutFit(workout, series, output, pauses = pauses)
            WorkoutFileFormat.TCX -> writeActivityWorkoutTcx(workout, series, output)
            WorkoutFileFormat.CSV -> writeActivityWorkoutCsv(workout, series.heartRate, output)
            WorkoutFileFormat.FIT_WITH_ROUTE ->
                writeActivityWorkoutFit(workout, series, output, points, routeBreakIndexes, pauses)
            WorkoutFileFormat.GPX -> writeActivityRouteGpx(workout, points, output, routeBreakIndexes)
            WorkoutFileFormat.KMZ -> writeActivityRouteKmz(workout, points, output, routeBreakIndexes)
        }
    }

    /**
     * Named apart from the full export, which may start in the same minute: neither file should
     * replace the other, nor an app that was given one find the other under its path. The two FITs
     * are told apart for the same reason.
     */
    fun fileName(format: WorkoutFileFormat): String {
        val name = workout.exportFileName(extension = format.extension, fallbackName = "workout")
        val suffix = if (format == WorkoutFileFormat.FIT_WITH_ROUTE) "-trimmed-route" else "-trimmed"
        return name.removeSuffix(".${format.extension}") + "$suffix.${format.extension}"
    }
}

/** Whether there is anything to trim: a stretch longer than the shortest one kept, with something recorded along it. */
internal fun ExerciseData.canTrim(series: ActivityWorkoutSeries): Boolean =
    WorkoutTrimTimeline(this).lastSecond > MinTrimmedSeconds &&
        (route.points.isNotEmpty() || series.heartRate.isNotEmpty() || series.speed.isNotEmpty() ||
            series.cadence.isNotEmpty() || series.power.isNotEmpty())

/**
 * The part of the workout inside [range]. Its figures are worked out again from the route and
 * samples left there. What the app knows only for the whole workout (steps, calories, floors, and
 * the notes, where a watch writes its own figures) is absent, not copied, so the result is built
 * from the fields that still hold rather than as a `copy` that clears the others.
 */
internal fun ExerciseData.trimmedTo(
    range: WorkoutTrimRange,
    series: ActivityWorkoutSeries,
    routeGapMeters: Int?,
): TrimmedWorkout {
    fun isKept(time: Instant) = !time.isBefore(range.start) && !time.isAfter(range.end)
    val kept = ActivityWorkoutSeries(
        heartRate = series.heartRate.filter { isKept(it.time) },
        speed = series.speed.filter { isKept(it.time) },
        cadence = series.cadence.filter { isKept(it.time) },
        power = series.power.filter { isKept(it.time) },
    )
    val pauses = SessionAxis(range.start, range.end, segments.toSessionPauses()).pauses
    val points = route.points.filter { isKept(it.time) }.sortedBy { it.time }
    val breaks = (points.routeGapBreakIndexes(routeGapMeters) + points.pauseBreakIndexes(pauses)).distinct().sorted()
    val legs = points.toContinuousRouteSegments(breaks)
    val trimmed = ExerciseData(
        id = id,
        title = title,
        exerciseType = exerciseType,
        startTime = range.start,
        endTime = range.end,
        durationMs = Duration.between(range.start, range.end).toMillis(),
        source = source,
        averagePowerWatts = kept.power.map { it.watts }
            .filter { it.isFinite() && it >= 0.0 }
            .takeIf { it.isNotEmpty() }
            ?.average(),
        elevationGainedMeters = if (points.count { it.altitudeMeters?.isFinite() == true } > 1) {
            legs.sumOf { RouteElevation.routeElevationGain(it) }
        } else {
            null
        },
        startZoneOffset = startZoneOffset,
        endZoneOffset = endZoneOffset,
        recordingMethod = recordingMethod,
        device = device,
        segments = pauses.map { pause ->
            ExerciseSegmentData(pause.start, pause.end, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, repetitions = 0)
        },
        route = ExerciseRouteData(route.status, points),
        isOwnEntry = isOwnEntry,
    ).withSampleBackfilledMetrics(kept.heartRate, kept.speed, kept.cadence)
    // The backfill's own distance runs on through a pause.
    val meters = if (points.size > 1) {
        legs.sumOf { leg -> RouteProgress.of(leg)?.metersAt(leg.last().time) ?: 0.0 }
    } else {
        trimmed.workoutExportTimeline(kept, pauses = pauses).lastOrNull()?.distanceMeters
    }
    return TrimmedWorkout(
        workout = trimmed.copy(totalDistanceMeters = meters?.takeIf { it > 0.0 }),
        series = kept,
        routeBreakIndexes = breaks,
        pauses = pauses,
    )
}

/** Before the first fix after each pause, unless the track went on through it. */
private fun List<ExerciseRoutePoint>.pauseBreakIndexes(pauses: List<SessionPause>): List<Int> =
    pauses.mapNotNull { pause ->
        val resumed = indexOfFirst { !it.time.isBefore(pause.end) }
        resumed.takeIf { it > 0 && this[it - 1].time.toEpochMilli() <= pause.start.toEpochMilli() }
    }

/** The shortest stretch Trim keeps, so the ends never meet. */
internal const val MinTrimmedSeconds = 1
private const val MillisPerSecond = 1_000L
