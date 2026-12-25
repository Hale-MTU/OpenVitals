package tech.mmarca.openvitals.features.activity

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipInputStream
import org.junit.Test
import tech.mmarca.healthcalculations.model.CaloriesBurnedSource
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.healthcalculations.model.movingDurationMs
import tech.mmarca.openvitals.core.fit.FitDecoder
import tech.mmarca.openvitals.domain.model.PowerSample
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.FitRouteParser

/**
 * A run of 20 minutes with a 5 minute pause in it, and then 5 minutes of the drive home: 1,800 m
 * before the pause, 90 m walked during it, 900 m after it, and 4,500 m by car up a hill.
 */
class WorkoutTrimTest {
    private val start = Instant.parse("2026-05-26T08:00:00.250Z")
    private val points = (0..600 step 10).map { fix(it, 3.0 * it) } +
        (900..1_200 step 10).map { fix(it, 1_890 + 3.0 * (it - 900)) } +
        (1_210..1_500 step 10).map { fix(it, 2_790 + 15.0 * (it - 1_200), altitude = 100.0 + (it - 1_200) / 5.0) }
    private val series = ActivityWorkoutSeries(
        heartRate = points.map { HeartRateSample(it.time, if (it.time <= at(1_200)) 150 else 80, "test") },
        power = points.map { PowerSample(it.time, if (it.time <= at(1_200)) 240.0 else 0.0) },
    )

    /** Moving seconds: the pause takes none, so the run ends at 900 of 1,200. */
    private val timeline = WorkoutTrimTimeline(workout())
    private val theRun = timeline.range(from = 0, until = 900)

    @Test
    fun `the timeline counts moving time and an end left alone is the workout's own`() {
        assertThat(timeline.lastSecond).isEqualTo(1_200)
        assertThat(timeline.range(0, 1_200)).isEqualTo(WorkoutTrimRange(start, at(1_500)))
        assertThat(timeline.range(60, 900)).isEqualTo(WorkoutTrimRange(at(60), at(1_200)))
    }

    @Test
    fun `a trimmed workout neither starts nor ends with a pause`() {
        assertThat(timeline.range(from = 600, until = 900).start).isEqualTo(at(900))
        assertThat(timeline.range(from = 0, until = 600).end).isEqualTo(at(600))
    }

    @Test
    fun `cutting the drive off leaves the run's own time, route and distance`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200).workout

        assertThat(run.endTime).isEqualTo(at(1_200))
        assertThat(run.route.points.last().time).isEqualTo(at(1_200))
        assertThat(run.durationMs).isEqualTo(1_200_000)
        assertThat(run.movingDurationMs()).isEqualTo(900_000)
        assertThat(run.totalDistanceMeters).isWithin(1.0).of(2_700.0)
        assertThat(run.elevationGainedMeters).isEqualTo(0.0)
    }

    @Test
    fun `cutting the start off leaves out what came before it`() {
        val rest = workout().trimmedTo(timeline.range(60, 900), series, routeGapMeters = 200).workout

        assertThat(rest.startTime).isEqualTo(at(60))
        assertThat(rest.route.points.first().time).isEqualTo(at(60))
        assertThat(rest.totalDistanceMeters).isWithin(1.0).of(2_520.0)
    }

    @Test
    fun `averages come from the samples left, not from the workout`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200).workout

        assertThat(run.averageHeartRateBpm).isEqualTo(150)
        assertThat(run.averagePowerWatts).isWithin(0.01).of(240.0)
    }

    @Test
    fun `a climb with many stops keeps its height, and a lift taken in a pause adds none`() {
        val climb = climbWithStops(liftMeters = 0.0)

        // The altitude filter holds back up to its 5 m step at the end of any climb.
        assertThat(climb).isWithin(5.0).of(40.0)
        assertThat(climbWithStops(liftMeters = 30.0)).isWithin(0.01).of(climb!!)
    }

    /**
     * The climb left after trimming ten seconds off the end of a hill of 40 m walked in ten stretches of 100
     * seconds and 4 m each, less than the altitude filter's step, with a minute's pause between them.
     * In the fifth pause a lift goes up [liftMeters].
     */
    private fun climbWithStops(liftMeters: Double): Double? {
        val climb = (0 until 10).flatMap { stretch ->
            val lift = if (stretch >= 5) liftMeters else 0.0
            (0..100 step 10).map { fix(stretch * 160 + it, 300.0 * stretch + 3.0 * it, altitude = 100.0 + 4.0 * stretch + it / 25.0 + lift) }
        }
        val hill = workout(route = ExerciseRouteData(ExerciseRouteStatus.DATA, climb)).copy(
            endTime = at(1_540),
            segments = (0 until 9).map {
                ExerciseSegmentData(at(it * 160 + 100), at((it + 1) * 160), ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, repetitions = 0)
            },
        )
        val trim = WorkoutTrimTimeline(hill).range(from = 0, until = 990)
        return hill.trimmedTo(trim, ActivityWorkoutSeries(), routeGapMeters = 200).workout.elevationGainedMeters
    }

    @Test
    fun `a figure known only for the whole workout is not copied`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200).workout

        assertThat(run.steps).isNull()
        assertThat(run.totalCaloriesKcal).isNull()
        assertThat(run.activeCaloriesKcal).isNull()
        assertThat(run.totalCaloriesSource).isEqualTo(CaloriesBurnedSource.NO_DATA)
        assertThat(run.floorsClimbed).isNull()
        assertThat(run.wheelchairPushes).isNull()
        assertThat(run.averageSpeedMetersPerSecond).isNull()
        assertThat(run.averageStepsCadenceRate).isNull()
        assertThat(run.averageCyclingCadenceRpm).isNull()
        // A watch writes its figures for the whole workout there.
        assertThat(run.notes).isNull()
        assertThat(run.laps).isEmpty()
    }

    @Test
    fun `without a route or speeds there is no distance rather than the whole one`() {
        val trimmed = workout(route = ExerciseRouteData()).trimmedTo(theRun, series, routeGapMeters = 200)

        assertThat(trimmed.workout.totalDistanceMeters).isNull()
        assertThat(trimmed.workout.elevationGainedMeters).isNull()
    }

    @Test
    fun `without a route the speeds give the distance, and a pause adds none`() {
        val speeds = ActivityWorkoutSeries(speed = points.map { SpeedSample(it.time, 3.0, "test") })
        val trimmed = workout(route = ExerciseRouteData()).trimmedTo(theRun, speeds, routeGapMeters = 200)

        assertThat(trimmed.workout.totalDistanceMeters).isWithin(0.01).of(2_700.0)
        val records = fitRecords(trimmed, WorkoutFileFormat.FIT)
        assertThat(records.last().values[RecordDistance]).isEqualTo(270_000)
    }

    @Test
    fun `the route breaks at a pause shorter than the gap setting, and at a gap`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200)
        assertThat(run.routeBreakIndexes).containsExactly(61)

        // The drive's fixes are 150 m apart, so a 100 m setting breaks between each.
        val all = workout().trimmedTo(timeline.range(0, 910), series, routeGapMeters = 100)
        assertThat(all.routeBreakIndexes).containsExactly(61, 92).inOrder()
    }

    @Test
    fun `a track that went on through the pause does not break there`() {
        val through = (points + (610..890 step 10).map { fix(it, 1_800.0) }).sortedBy { it.time }
        val run = workout(route = ExerciseRouteData(ExerciseRouteStatus.DATA, through))
            .trimmedTo(theRun, series, routeGapMeters = 200)

        assertThat(run.routeBreakIndexes).isEmpty()
    }

    @Test
    fun `the FIT with the route holds only the run, and its records agree with its totals`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200)
        val file = bytes(run, WorkoutFileFormat.FIT_WITH_ROUTE)
        val parsed = FitRouteParser.parse(file, fileName = "run.fit")

        assertThat(parsed.points).hasSize(92)
        assertThat(parsed.distanceMeters).isWithin(1.0).of(2_700.0)
        assertThat(parsed.totalCaloriesKcal).isNull()
        val distances = fitRecords(run, WorkoutFileFormat.FIT_WITH_ROUTE).map { it.values.getValue(RecordDistance) }
        assertThat(distances).isInOrder()
        assertThat(distances.last() / 100.0).isWithin(1.0).of(run.workout.totalDistanceMeters!!)
        // The 90 m walked during the pause are not covered by the record that resumes. Records are on
        // whole seconds, a quarter of one off these fixes.
        assertThat((distances[61] - distances[60]) / 100.0).isLessThan(1.0)
        val session = FitDecoder.readFile(file, 0).messages.single { it.globalMessageNumber == SessionMessage }
        assertThat(session.values[SessionElapsedTime]).isEqualTo(1_200_000)
        assertThat(session.values[SessionTimerTime]).isEqualTo(900_000)
    }

    @Test
    fun `the FIT without the route has no position`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200)

        assertThat(FitRouteParser.parse(bytes(run, WorkoutFileFormat.FIT), fileName = "run.fit").points).isEmpty()
    }

    @Test
    fun `the KMZ draws a track on each side of the pause and says nothing about the drive`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200)
        val kml = ZipInputStream(ByteArrayInputStream(bytes(run, WorkoutFileFormat.KMZ))).use { zip ->
            zip.nextEntry
            zip.readBytes().decodeToString()
        }

        assertThat(Regex("<gx:Track>").findAll(kml).count()).isEqualTo(2)
        assertThat(kml).contains(at(1_200).toString())
        assertThat(kml).doesNotContain(at(1_210).toString())
        assertThat(kml).doesNotContain("Best km")
    }

    @Test
    fun `the GPX breaks at the pause`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200)
        val output = ByteArrayOutputStream()
        writeActivityRouteGpx(
            run.workout, run.workout.route.points, output, run.routeBreakIndexes, recordingXmlSerializer(),
        )

        assertThat(Regex("<trkseg>").findAll(output.toString("UTF-8")).count()).isEqualTo(2)
    }

    @Test
    fun `the CSV leaves blank what is not known for the part`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200)
        val (header, values) = bytes(run, WorkoutFileFormat.CSV).decodeToString().trim().split("\r\n").map { it.split(",") }
        val row = header.zip(values).toMap()

        assertThat(row["duration_seconds"]).isEqualTo("1200")
        assertThat(row["average_heart_rate_bpm"]).isEqualTo("150")
        assertThat(row["max_heart_rate_bpm"]).isEqualTo("150")
        listOf("steps", "total_calories_kcal", "active_calories_kcal", "floors_climbed", "notes").forEach { column ->
            assertThat(row[column]).isEmpty()
        }
    }

    @Test
    fun `a trimmed file never takes the full export's name`() {
        val run = workout().trimmedTo(theRun, series, routeGapMeters = 200)
        val names = WorkoutFileFormat.entries.map { run.fileName(it) }
        val full = ActivityWorkoutExportFormat.entries.map { workout().workoutExportFileName(it) } +
            ActivityRouteExportFormat.entries.map { workout().routeExportFileName(it) }

        assertThat(names).containsNoDuplicates()
        assertThat(names).containsNoneIn(full)
        assertThat(run.fileName(WorkoutFileFormat.GPX)).endsWith("-trimmed.gpx")
    }

    @Test
    fun `trim is offered only where something was recorded along the way`() {
        val bare = workout(route = ExerciseRouteData())

        assertThat(workout().canTrim(ActivityWorkoutSeries())).isTrue()
        assertThat(bare.canTrim(series)).isTrue()
        assertThat(bare.canTrim(ActivityWorkoutSeries())).isFalse()
        assertThat(bare.copy(endTime = start.plusSeconds(1), segments = emptyList()).canTrim(series)).isFalse()
    }

    private fun bytes(trimmed: TrimmedWorkout, format: WorkoutFileFormat): ByteArray =
        ByteArrayOutputStream().also { trimmed.write(format, it) }.toByteArray()

    private fun fitRecords(trimmed: TrimmedWorkout, format: WorkoutFileFormat) =
        FitDecoder.readFile(bytes(trimmed, format), 0).messages.filter { it.globalMessageNumber == RecordMessage }

    private fun at(second: Int): Instant = start.plusSeconds(second.toLong())

    private fun fix(second: Int, metersNorth: Double, altitude: Double = 100.0) = ExerciseRoutePoint(
        time = at(second),
        latitude = 41.0 + metersNorth / MetersPerDegree,
        longitude = 2.0,
        altitudeMeters = altitude,
        horizontalAccuracyMeters = null,
        verticalAccuracyMeters = null,
    )

    private fun workout(route: ExerciseRouteData = ExerciseRouteData(ExerciseRouteStatus.DATA, points)) = ExerciseData(
        id = "activity-1",
        title = "Morning run",
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        startTime = start,
        endTime = at(1_500),
        durationMs = 1_500_000,
        source = "test",
        totalDistanceMeters = 7_290.0,
        totalCaloriesKcal = 400.0,
        activeCaloriesKcal = 350.0,
        steps = 3_000,
        wheelchairPushes = 5,
        averageSpeedMetersPerSecond = 6.0,
        averagePowerWatts = 180.0,
        averageStepsCadenceRate = 160.0,
        averageCyclingCadenceRpm = 80.0,
        averageHeartRateBpm = 130,
        floorsClimbed = 9,
        elevationGainedMeters = 60.0,
        notes = "Best km 2 at 5:33/km",
        segments = listOf(
            ExerciseSegmentData(at(600), at(900), ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, repetitions = 0),
        ),
        route = route,
    )

    private companion object {
        /** On the app's spherical earth. */
        const val MetersPerDegree = 111_194.93
        const val RecordMessage = 20
        const val RecordDistance = 5
        const val SessionMessage = 18
        const val SessionElapsedTime = 7
        const val SessionTimerTime = 8
    }
}
