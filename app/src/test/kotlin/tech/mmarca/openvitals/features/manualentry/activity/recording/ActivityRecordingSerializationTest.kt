package tech.mmarca.openvitals.features.manualentry.activity.recording

import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardLayout
import tech.mmarca.openvitals.domain.preferences.RecordingSportColor
import tech.mmarca.openvitals.domain.preferences.RecordingSportIcon
import tech.mmarca.openvitals.domain.preferences.RecordingSportSnapshot

import android.content.Context
import androidx.health.connect.client.records.ExerciseSessionRecord
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.domain.model.BleCyclingCadenceSample
import tech.mmarca.openvitals.domain.model.BleHeartRateSample
import tech.mmarca.openvitals.domain.model.BlePowerSample
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.model.BleSpeedSample
import tech.mmarca.openvitals.domain.model.BleStepsCadenceSample
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

/** Metadata goes to SharedPreferences and route points to a file, so the round-trip drives both halves of [ActivityRecordingStore]. */
class ActivityRecordingSerializationTest {

    private lateinit var filesDir: File
    private lateinit var context: Context
    private lateinit var store: ActivityRecordingStore
    private lateinit var preferences: FakeSharedPreferences

    @Before fun setUp() {
        filesDir = Files.createTempDirectory("activity-recording-store").toFile()
        context = mockk()
        preferences = FakeSharedPreferences()
        every { context.getSharedPreferences(any(), any()) } returns preferences
        every { context.filesDir } returns filesDir
        store = ActivityRecordingStore(context)
    }

    @After fun tearDown() {
        filesDir.deleteRecursively()
    }

    @Test fun `recording recovers its sport display and chosen columns without a catalog lookup`() {
        val base = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        val sport = RecordingSportSnapshot("a".repeat(32), "Track", base.toString(), RecordingSportIcon.RUN, RecordingSportColor.PRIMARY, 8.5)
        val layout = ActivityRecordingDashboardLayout().withColumns(3)
        store.storeMetadata(ActivityRecordingState(
            status = ActivityRecordingStatus.PAUSED, activityTypeId = sport.id, customSport = sport,
            exerciseType = base, startTime = Instant.parse("2026-01-01T00:00:00Z"), dashboardLayout = layout,
        ))
        val restored = store.restore()
        assertEquals(sport, restored.customSport)
        assertEquals(layout, restored.dashboardLayout)
        assertEquals(base, restored.resolvedActivityType()?.exerciseType)
    }

    @Test fun `sensor samples survive their text round-trip`() {
        val at = Instant.parse("2026-05-26T08:31:00Z")
        val samples = BleRecordingSampleBuffer(
            heartRateSamples = listOf(BleHeartRateSample(at, 142L)),
            powerSamples = listOf(BlePowerSample(at, 231.5)),
            cyclingCadenceSamples = listOf(BleCyclingCadenceSample(at, 88L)),
            speedSamples = listOf(BleSpeedSample(at, 7.25, isRunning = false), BleSpeedSample(at, 3.1, isRunning = true)),
            stepsCadenceSamples = listOf(BleStepsCadenceSample(at, 172L)),
        )

        assertEquals(samples, samples.encodeSamples().decodeSamples())
    }

    @Test fun `a sample line that does not parse is skipped, the rest are kept`() {
        val decoded = "H,1769413860000,142\nH,not-a-time,150\nX,1,2\n\nP,1769413860000,200.0\n".decodeSamples()

        assertEquals(listOf(142L), decoded.heartRateSamples.map { it.beatsPerMinute })
        assertEquals(listOf(200.0), decoded.powerSamples.map { it.watts })
    }

    @Test fun `recording state survives a SharedPreferences round-trip`() {
        val start = Instant.parse("2026-05-26T08:30:00Z")
        val state = ActivityRecordingState(
            status = ActivityRecordingStatus.RECORDING,
            recordingKind = ActivityRecordingKind.GPS_ROUTE,
            activityTypeId = "push_ups",
            exerciseType = 12,
            startTime = start,
            totalPausedMillis = 5_000L,
            pauseIntervals = listOf(
                ActivityPauseInterval(
                    startTime = start.plus(Duration.ofSeconds(60)),
                    endTime = start.plus(Duration.ofSeconds(90)),
                ),
            ),
            points = listOf(
                ExerciseRoutePoint(
                    time = start,
                    latitude = 59.0,
                    longitude = 24.0,
                    altitudeMeters = 10.0,
                    horizontalAccuracyMeters = 5.0,
                    verticalAccuracyMeters = null,
                ),
                ExerciseRoutePoint(
                    time = start.plus(Duration.ofSeconds(60)),
                    latitude = 59.001,
                    longitude = 24.002,
                    altitudeMeters = 18.0,
                    horizontalAccuracyMeters = 4.0,
                    verticalAccuracyMeters = 6.0,
                ),
            ),
            routeBreakIndexes = listOf(1),
            markers = listOf(
                ActivityRecordingMarker(
                    id = "marker-1",
                    time = start.plus(Duration.ofSeconds(30)),
                    latitude = 59.0005,
                    longitude = 24.001,
                    altitudeMeters = 12.0,
                    name = "Water stop",
                    note = "refill",
                ),
            ),
            distanceMeters = 111.2,
            elevationGainedMeters = 8.0,
            repetitionCount = 4L,
            repetitionSets = listOf(
                ActivityRecordedRepetitionSet(repetitions = 8, restSeconds = 60, activeMillis = 120_000),
            ),
            lastAccuracyMeters = 4.0,
            lastLocationTime = start.plus(Duration.ofSeconds(60)),
            goal = "calories:400",
            goalKcal = 412.0,
            goalReachedAt = start.plus(Duration.ofMinutes(40)),
        )

        store.storeMetadata(state)
        store.replaceRoutePoints(state.points)
        val restored = store.restore()

        assertEquals(ActivityRecordingStatus.RECORDING, restored.status)
        assertEquals("push_ups", restored.activityTypeId)
        assertEquals(12, restored.exerciseType)
        assertEquals(start, restored.startTime)
        assertEquals(5_000L, restored.totalPausedMillis)
        assertEquals(1, restored.pauseIntervals.size)
        assertEquals(2, restored.points.size)
        assertEquals(59.001, restored.points[1].latitude, 1e-9)
        assertEquals(6.0, restored.points[1].verticalAccuracyMeters!!, 1e-9)
        assertEquals(listOf(1), restored.routeBreakIndexes)
        assertEquals(1, restored.markers.size)
        assertEquals("Water stop", restored.markers.first().name)
        assertEquals("refill", restored.markers.first().note)
        assertEquals(111.2, restored.distanceMeters, 1e-4)
        assertEquals(8.0, restored.elevationGainedMeters, 1e-6)
        assertEquals(4L, restored.repetitionCount)
        assertEquals(60L, restored.repetitionSets.single().restSeconds)
        assertEquals(4.0, restored.lastAccuracyMeters!!, 1e-6)
        // A calorie goal met before the process died is still met when the workout is saved.
        assertEquals("calories:400", restored.goal)
        assertEquals(412.0, restored.goalKcal!!, 1e-3)
        assertEquals(start.plus(Duration.ofMinutes(40)), restored.goalReachedAt)
    }

    @Test fun `an interrupted route or sample rewrite keeps the last complete recording`() {
        val start = Instant.parse("2026-05-26T08:30:00Z")
        val point = ExerciseRoutePoint(start, 59.0, 24.0, null, null, null)
        val samples = BleRecordingSampleBuffer(heartRateSamples = listOf(BleHeartRateSample(start, 142L)))
        val state = ActivityRecordingState(status = ActivityRecordingStatus.RECORDING, startTime = start, points = listOf(point))
        store.storeFinished(state, start.plusSeconds(60), samples)
        val stagedRoute = File(filesDir, RecordingRoutePointsFileName + RecordingRewriteSuffix)
        val stagedSamples = File(filesDir, FinishedRecordingSamplesFileName + RecordingRewriteSuffix)
        stagedRoute.writeText(point.copy(latitude = 60.0).encodeRoutePoint() + "\npartial")
        stagedSamples.writeText("H,${start.toEpochMilli()},180\npartial")

        val recovered = requireNotNull(ActivityRecordingStore(context).restoreFinished())

        assertEquals(listOf(point), recovered.state.points)
        assertEquals(samples, recovered.bleSamples)
        assertFalse(stagedRoute.exists())
        assertFalse(stagedSamples.exists())
    }

    @Test fun `pause reasons survive restart and legacy and unknown reasons stay manual`() {
        val start = Instant.parse("2026-05-26T08:30:00Z")
        val motion = ActivityRecordingState(
            status = ActivityRecordingStatus.PAUSED,
            recordingKind = ActivityRecordingKind.GPS_ROUTE,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            startTime = start,
            pausedStartedAt = start.plusSeconds(10),
            pauseReason = ActivityRecordingPauseReason.MOTION,
            motionPauseEnabled = true,
        )
        store.storeMetadata(motion)
        val restored = store.restore()
        assertEquals(ActivityRecordingPauseReason.MOTION, restored.pauseReason)
        assertEquals(motion.pausedStartedAt, restored.pausedStartedAt)
        assertTrue(restored.canObserveRecordingMotion)

        store.storeMetadata(motion.copy(pauseReason = ActivityRecordingPauseReason.MANUAL))
        assertEquals(ActivityRecordingPauseReason.MANUAL, store.restore().pauseReason)

        preferences.edit().putString(KeyRecordingPauseReason, "unknown").apply()
        assertEquals(ActivityRecordingPauseReason.MANUAL, store.restore().pauseReason)
        preferences.edit().remove(KeyRecordingPauseReason).remove(KeyRecordingMotionPauseEnabled).apply()
        assertEquals(ActivityRecordingPauseReason.MANUAL, store.restore().pauseReason)
    }

    @Test fun `idle state clears persisted recording keys`() {
        store.storeMetadata(
            ActivityRecordingState(
                status = ActivityRecordingStatus.RECORDING,
                activityTypeId = "run",
            ),
        )
        assertEquals(ActivityRecordingStatus.RECORDING, store.restore().status)

        store.storeMetadata(ActivityRecordingState())

        assertEquals(ActivityRecordingStatus.IDLE, store.restore().status)
        assertTrue(store.restore().activityTypeId == null)
    }

    @Test fun `a plan run round-trips its steps, cursor and typed sets`() {
        val state = ActivityRecordingState(
            status = ActivityRecordingStatus.RESTING,
            recordingKind = ActivityRecordingKind.REPETITION,
            activityTypeId = "calisthenics",
            exerciseType = 12,
            startTime = Instant.parse("2026-08-26T17:00:00Z"),
            restStartedAt = Instant.parse("2026-08-26T17:02:00Z"),
            repetitionRestSeconds = 30L,
            planId = "plan-1",
            planTitle = "Strength, day 1",
            planStepIndex = 1,
            planSteps = listOf(
                ActivityPlanRunStep(
                    segmentType = 1,
                    label = "Push-ups, wide",
                    goalKind = ActivityPlanGoalKind.REPS,
                    goalValue = 10L,
                    restSeconds = 30L,
                    blockIndex = 0,
                    round = 1,
                    rounds = 2,
                    sensorTypeId = "push_ups",
                    weightKg = 12.5,
                    setIndex = 2,
                    sets = 3,
                ),
                ActivityPlanRunStep(
                    segmentType = 44,
                    label = "Plank",
                    goalKind = ActivityPlanGoalKind.SECONDS,
                    goalValue = 45L,
                    restSeconds = 0L,
                    blockIndex = 1,
                    round = 1,
                    rounds = 1,
                    sensorTypeId = null,
                ),
            ),
            repetitionSets = listOf(
                ActivityRecordedRepetitionSet(
                    repetitions = 10L,
                    restSeconds = 30L,
                    activeMillis = 25_000L,
                    segmentType = 1,
                    label = "Push-ups, wide",
                    weightKg = 12.5,
                ),
                ActivityRecordedRepetitionSet(
                    repetitions = 0L,
                    restSeconds = 0L,
                    activeMillis = 45_000L,
                    segmentType = 44,
                    label = "Plank",
                    isDuration = true,
                ),
            ),
        )

        store.storeMetadata(state)
        val restored = store.restore()

        assertEquals(state.planId, restored.planId)
        assertEquals(state.planTitle, restored.planTitle)
        assertEquals(state.planStepIndex, restored.planStepIndex)
        assertEquals(state.planSteps, restored.planSteps)
        assertEquals(state.repetitionSets, restored.repetitionSets)
    }

    @Test fun `plan steps and sets written before weights still decode`() {
        store.storeMetadata(
            ActivityRecordingState(
                status = ActivityRecordingStatus.RECORDING,
                recordingKind = ActivityRecordingKind.REPETITION,
                startTime = Instant.parse("2026-08-26T17:00:00Z"),
                planId = "plan-1",
            ),
        )
        preferences.edit()
            .putString(KeyPlanSteps, "1,REPS,10,30,0,1,2,push_ups,")
            .putString(KeyRepetitionSets, "10,30,25000,1,0,,0")
            .apply()

        val restored = store.restore()

        assertEquals(
            listOf(
                ActivityPlanRunStep(
                    segmentType = 1,
                    label = null,
                    goalKind = ActivityPlanGoalKind.REPS,
                    goalValue = 10L,
                    restSeconds = 30L,
                    blockIndex = 0,
                    round = 1,
                    rounds = 2,
                    sensorTypeId = "push_ups",
                ),
            ),
            restored.planSteps,
        )
        assertEquals(
            listOf(
                ActivityRecordedRepetitionSet(
                    repetitions = 10L,
                    restSeconds = 30L,
                    activeMillis = 25_000L,
                    segmentType = 1,
                    planStepIndex = 0,
                ),
            ),
            restored.repetitionSets,
        )
    }

    @Test fun `repetition sets written before plan runs still decode`() {
        store.storeMetadata(
            ActivityRecordingState(
                status = ActivityRecordingStatus.RECORDING,
                recordingKind = ActivityRecordingKind.REPETITION,
                startTime = Instant.parse("2026-08-26T17:00:00Z"),
            ),
        )
        preferences.edit().putString(KeyRepetitionSets, "8,60,30000\n6,0,20000").apply()

        val restored = store.restore()

        assertEquals(
            listOf(
                ActivityRecordedRepetitionSet(repetitions = 8L, restSeconds = 60L, activeMillis = 30_000L),
                ActivityRecordedRepetitionSet(repetitions = 6L, restSeconds = 0L, activeMillis = 20_000L),
            ),
            restored.repetitionSets,
        )
    }
}
