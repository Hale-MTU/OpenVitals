package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.PlannedExerciseStep
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.openvitals.domain.model.BleRecordingMetrics
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.model.PlannedExerciseBlockData
import tech.mmarca.openvitals.domain.model.PlannedExerciseCompletion
import tech.mmarca.openvitals.domain.model.PlannedExerciseData
import tech.mmarca.openvitals.domain.model.PlannedExercisePerformanceTarget
import tech.mmarca.openvitals.domain.model.PlannedExerciseStepData
import tech.mmarca.openvitals.domain.model.restPlanStep
import tech.mmarca.openvitals.domain.model.withLastRestKept
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardLayout
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.features.manualentry.activity.DefaultActivityEntryTypes
import tech.mmarca.openvitals.openwatch.OpenWatchSensors
import tech.mmarca.openvitals.util.MainDispatcherRule

/** The plan cursor inside a repetition recording: rep steps end at their target, timed steps on a deadline. */
@OptIn(ExperimentalCoroutinesApi::class)
class ActivityRecordingPlanRunTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val calisthenics = DefaultActivityEntryTypes.single { it.id == "calisthenics" }

    private lateinit var filesDir: File
    private lateinit var preferences: FakeSharedPreferences
    private lateinit var context: Context
    private lateinit var preferencesRepository: PreferencesRepository

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 0L
        mockkStatic(ContextCompat::class)
        every { ContextCompat.startForegroundService(any(), any()) } returns Unit
        mockkObject(ActivityRecordingService.Companion)
        every { ActivityRecordingService.intent(any(), any()) } returns mockk(relaxed = true)
        mockkConstructor(Intent::class)

        filesDir = Files.createTempDirectory("activity-recording-plan").toFile()
        preferences = FakeSharedPreferences()
        context = mockk(relaxed = true)
        every { context.getSharedPreferences(any(), any()) } returns preferences
        every { context.filesDir } returns filesDir
        every { context.getString(any()) } returns "recording error"
        every { context.getString(any(), *anyVararg()) } returns "cue"
        preferencesRepository = mockk()
        every { preferencesRepository.activityRecordingPreferences() } returns ActivityRecordingPreferences()
        every { preferencesRepository.activityRecordingDashboardLayout(any()) } returns
            ActivityRecordingDashboardLayout()
    }

    @After fun tearDown() {
        filesDir.deleteRecursively()
        unmockkAll()
    }

    private fun controller() = ActivityRecordingController(
        context = context,
        preferencesRepository = preferencesRepository,
        sensors = mockk<OpenWatchSensors>(relaxed = true).also { coordinator ->
            every { coordinator.metrics } returns MutableStateFlow(BleRecordingMetrics())
            every { coordinator.stopRecording() } returns BleRecordingSampleBuffer()
        },
        coMapsNavigationRepository = mockk(relaxed = true),
        coMapsGuidanceFeed = tech.mmarca.openvitals.comaps.CoMapsGuidanceFeed(mockk(relaxed = true)),
        recordingStore = ActivityRecordingStore(context),
    )

    private fun plan(): PlannedExerciseData = PlannedExerciseData(
        id = "plan-1",
        title = "Strength",
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS,
        startTime = Instant.parse("2026-08-26T17:00:00Z"),
        endTime = Instant.parse("2026-08-26T17:20:00Z"),
        hasExplicitTime = true,
        completedExerciseSessionId = null,
        notes = null,
        blockCount = 2,
        source = "tech.mmarca.openvitals",
        blocks = listOf(
            PlannedExerciseBlockData(
                repetitions = 2,
                description = "Push-ups",
                steps = listOf(
                    PlannedExerciseStepData(
                        exerciseType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT,
                        exercisePhase = PlannedExerciseStep.EXERCISE_PHASE_ACTIVE,
                        description = "Push-ups",
                        completion = PlannedExerciseCompletion.Repetitions(3),
                    ),
                    restPlanStep(30),
                ),
            ),
            PlannedExerciseBlockData(
                repetitions = 1,
                description = null,
                steps = listOf(
                    PlannedExerciseStepData(
                        exerciseType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK,
                        exercisePhase = PlannedExerciseStep.EXERCISE_PHASE_ACTIVE,
                        description = null,
                        completion = PlannedExerciseCompletion.DurationSeconds(45),
                    ),
                ),
            ),
        ),
    )

    @Test fun `a rep step ends at its target and rests for its own seconds`() {
        val recorder = controller()
        assertTrue(recorder.startPlanRecording(plan(), calisthenics))
        val started = recorder.state.value
        assertEquals(ActivityRecordingKind.REPETITION, started.recordingKind)
        assertEquals("plan-1", started.planId)
        assertEquals(3, started.planSteps.size)
        assertEquals(0, started.planStepIndex)
        assertEquals(30L, started.repetitionRestSeconds)

        repeat(2) { recorder.acceptRecognizedRepetition() }
        assertEquals(ActivityRecordingStatus.RECORDING, recorder.state.value.status)
        recorder.acceptRecognizedRepetition()

        val resting = recorder.state.value
        assertEquals(ActivityRecordingStatus.RESTING, resting.status)
        assertEquals(1, resting.planStepIndex)
        assertEquals(30L, resting.repetitionRestSeconds)
        assertNotNull(resting.restStartedAt)
        val set = resting.repetitionSets.single()
        assertEquals(3L, set.repetitions)
        assertEquals(30L, set.restSeconds)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT, set.segmentType)
        assertEquals("Push-ups", set.label)
        assertFalse(set.isDuration)

        recorder.startNextRepetitionSet()
        val next = recorder.state.value
        assertEquals(ActivityRecordingStatus.RECORDING, next.status)
        assertEquals(1, next.planStepIndex)
        assertEquals(0L, next.currentSetRepetitionCount)
        assertNotNull(next.currentSetStartedAt)
    }

    @Test fun `a plan of timed steps runs over the activity's own recording`() {
        val hiit = DefaultActivityEntryTypes.single {
            it.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
        }
        val planks = plan().copy(exerciseType = hiit.exerciseType, blocks = plan().blocks.drop(1))
        val recorder = controller()
        recorder.pendingGoal = "time:600"
        assertTrue(recorder.startRecording(hiit, initialFix = null, repetitionRestSeconds = 0L, plan = planks))

        val started = recorder.state.value
        assertEquals(ActivityRecordingKind.TIMED, started.recordingKind)
        assertEquals(45L, started.timedPlan?.parts?.single()?.seconds)
        assertNull(started.goal)
        assertFalse(started.isPlanRun)
        assertNull(started.currentPlanStep)
        assertTrue(started.keepScreenOnDuringRecording)

        // The process may die: the plan comes back with the recording.
        assertEquals(started.timedPlan, controller().state.value.timedPlan)

        // The set run's Done does nothing here.
        recorder.completeCurrentPlanStep()
        assertEquals(started, recorder.state.value)

        val snapshot = requireNotNull(recorder.finishRecording())
        assertEquals("plan-1", snapshot.planId)
        assertTrue(snapshot.repetitionSets.isEmpty())
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK, snapshot.planSegments.single().segmentType)
    }

    @Test fun `counting the rest of a set at once ends the step with the whole count`() {
        val recorder = controller()
        assertTrue(recorder.startPlanRecording(plan(), calisthenics))
        recorder.adjustRepetitionCount(1)

        // What holding + sends: the reps still missing from the target of 3.
        recorder.adjustRepetitionCount(2)

        val resting = recorder.state.value
        assertEquals(ActivityRecordingStatus.RESTING, resting.status)
        assertEquals(1, resting.planStepIndex)
        assertEquals(3L, resting.repetitionSets.single().repetitions)
        assertEquals(3L, resting.repetitionCount)
    }

    @Test fun `a rest ends by itself, on the thread that owns the state`() {
        // The rest timer used to fire on Dispatchers.IO and write the state from there, racing
        // the main thread's own writes. On the main dispatcher the test clock can drive it.
        val recorder = controller()
        assertTrue(recorder.startPlanRecording(plan(), calisthenics))
        repeat(3) { recorder.acceptRecognizedRepetition() }
        assertEquals(ActivityRecordingStatus.RESTING, recorder.state.value.status)

        mainDispatcherRule.testDispatcher.scheduler.advanceTimeBy(31_000L)
        mainDispatcherRule.testDispatcher.scheduler.runCurrent()

        val next = recorder.state.value
        assertEquals(ActivityRecordingStatus.RECORDING, next.status)
        assertEquals(1, next.planStepIndex)
    }

    @Test fun `a completed step records the plan's weight on its set`() {
        val pushUps = plan().blocks.first()
        val weighted = plan().copy(
            blocks = listOf(
                pushUps.copy(
                    steps = listOf(
                        pushUps.steps.first().copy(performanceTargets = listOf(PlannedExercisePerformanceTarget.Weight(50.0))),
                        restPlanStep(30),
                    ),
                ),
            ),
        )
        val recorder = controller()
        assertTrue(recorder.startPlanRecording(weighted, calisthenics))
        assertEquals(50.0, recorder.state.value.currentPlanStep!!.weightKg!!, 0.0)

        repeat(3) { recorder.acceptRecognizedRepetition() }

        assertEquals(50.0, recorder.state.value.repetitionSets.single().weightKg!!, 0.0)
        // Finish, or the rest timer outlives the test and fires into another one.
        recorder.finishRecording()
    }

    @Test fun `a timed step ends on its deadline and the last step rests for nothing`() {
        val recorder = controller()
        recorder.startPlanRecording(plan(), calisthenics)
        recorder.skipPlanStep()
        recorder.skipPlanStep()
        val plank = recorder.state.value
        assertEquals(2, plank.planStepIndex)
        assertEquals(ActivityRecordingStatus.RECORDING, plank.status)
        assertTrue(plank.repetitionSets.isEmpty())
        assertNotNull(plank.planStepRemaining())

        mainDispatcherRule.testDispatcher.scheduler.advanceTimeBy(46_000L)
        mainDispatcherRule.testDispatcher.scheduler.runCurrent()

        val done = recorder.state.value
        assertTrue(done.isPlanComplete)
        assertEquals(ActivityRecordingStatus.RECORDING, done.status)
        val set = done.repetitionSets.single()
        assertTrue(set.isDuration)
        assertEquals(0L, set.repetitions)
        assertEquals(0L, set.restSeconds)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK, set.segmentType)
        assertNull(set.label)
    }

    @Test fun `done with nothing counted is a skip, done on a plank records the time held`() {
        val recorder = controller()
        recorder.startPlanRecording(plan(), calisthenics)

        recorder.completeCurrentPlanStep()
        assertEquals(1, recorder.state.value.planStepIndex)
        assertTrue(recorder.state.value.repetitionSets.isEmpty())
        assertEquals(ActivityRecordingStatus.RECORDING, recorder.state.value.status)

        recorder.skipPlanStep()
        recorder.completeCurrentPlanStep()
        val done = recorder.state.value
        assertTrue(done.isPlanComplete)
        assertTrue(done.repetitionSets.single().isDuration)
        assertNull(done.currentSetStartedAt)
    }

    @Test fun `finishing mid-plank closes the open step and names the plan`() {
        val recorder = controller()
        recorder.startPlanRecording(plan(), calisthenics)
        recorder.skipPlanStep()
        recorder.skipPlanStep()

        val snapshot = recorder.finishRecording()

        assertNotNull(snapshot)
        assertEquals("plan-1", snapshot!!.planId)
        assertEquals("Strength", snapshot.planTitle)
        val set = snapshot.repetitionSets.single()
        assertTrue(set.isDuration)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK, set.segmentType)
        assertFalse(recorder.state.value.isActive)
    }

    @Test fun `a plan run restored after process death keeps its cursor and re-arms the plank`() {
        val first = controller()
        first.startPlanRecording(plan(), calisthenics)
        first.acceptRecognizedRepetition()
        first.completeCurrentPlanStep()
        first.startNextRepetitionSet()
        first.skipPlanStep()
        assertEquals(2, first.state.value.planStepIndex)

        val restored = controller()
        val state = restored.state.value
        assertTrue(state.isPlanRun)
        assertEquals(first.state.value.planSteps, state.planSteps)
        assertEquals(2, state.planStepIndex)
        assertEquals("plan-1", state.planId)
        assertEquals(1, state.repetitionSets.size)
        assertEquals("Push-ups", state.repetitionSets.single().label)

        mainDispatcherRule.testDispatcher.scheduler.advanceTimeBy(46_000L)
        mainDispatcherRule.testDispatcher.scheduler.runCurrent()
        assertTrue(restored.state.value.isPlanComplete)
    }

    @Test fun `back reopens the step just finished with its count, and drops nothing on a skipped one`() {
        val recorder = controller()
        recorder.startPlanRecording(plan(), calisthenics)
        repeat(3) { recorder.acceptRecognizedRepetition() }
        assertEquals(ActivityRecordingStatus.RESTING, recorder.state.value.status)

        recorder.undoPlanStep()
        val reopened = recorder.state.value
        assertEquals(ActivityRecordingStatus.RECORDING, reopened.status)
        assertEquals(0, reopened.planStepIndex)
        assertEquals(3L, reopened.currentSetRepetitionCount)
        assertTrue(reopened.repetitionSets.isEmpty())
        assertNull(reopened.restStartedAt)

        // Take the phantom rep away and end the set again: two reps recorded.
        recorder.adjustRepetitionCount(-1)
        recorder.completeCurrentPlanStep()
        assertEquals(2L, recorder.state.value.repetitionSets.single().repetitions)
        assertEquals(0, recorder.state.value.repetitionSets.single().planStepIndex)

        // Skip the second set, then Back from the plank: the skipped step recorded nothing, so nothing is popped.
        recorder.startNextRepetitionSet()
        recorder.skipPlanStep()
        assertEquals(2, recorder.state.value.planStepIndex)
        recorder.undoPlanStep()
        assertEquals(1, recorder.state.value.planStepIndex)
        assertEquals(1, recorder.state.value.repetitionSets.size)
        assertEquals(0L, recorder.state.value.currentSetRepetitionCount)
    }

    @Test fun `back from a completed plan reopens the last step`() {
        val recorder = controller()
        recorder.startPlanRecording(plan(), calisthenics)
        recorder.skipPlanStep()
        recorder.skipPlanStep()
        recorder.completeCurrentPlanStep()
        assertTrue(recorder.state.value.isPlanComplete)

        recorder.undoPlanStep()

        val state = recorder.state.value
        assertFalse(state.isPlanComplete)
        assertEquals(2, state.planStepIndex)
        assertTrue(state.repetitionSets.isEmpty())
        assertNotNull(state.planStepRemaining())
    }

    /** Two planks of 20 seconds, each followed by 10 seconds of rest, as the builder stores two sets. */
    private fun intervals(keepLastRest: Boolean): PlannedExerciseData {
        val plank = plan().blocks.last().steps.single().copy(completion = PlannedExerciseCompletion.DurationSeconds(20))
        val block = PlannedExerciseBlockData(1, null, listOf(plank, restPlanStep(10), plank, restPlanStep(10)))
        return plan().copy(blocks = listOf(block).withLastRestKept(keepLastRest))
    }

    private fun advanceSeconds(seconds: Long) {
        mainDispatcherRule.testDispatcher.scheduler.advanceTimeBy(seconds * 1_000L)
        mainDispatcherRule.testDispatcher.scheduler.runCurrent()
    }

    /** The recording as a new process finds it, with the rest in progress begun [seconds] ago. */
    private fun restoredAfterResting(seconds: Long): ActivityRecordingController {
        preferences.edit().putLong(KeyRestStartedAt, Instant.now().minusSeconds(seconds).toEpochMilli()).commit()
        return controller()
    }

    @Test fun `a plan that does not keep its last rest ends with the last step`() {
        val recorder = controller()
        recorder.startPlanRecording(intervals(keepLastRest = false), calisthenics)
        recorder.skipPlanStep()

        advanceSeconds(21)

        val done = recorder.state.value
        assertTrue(done.isPlanComplete)
        assertEquals(ActivityRecordingStatus.RECORDING, done.status)
        assertEquals(0L, done.repetitionSets.single().restSeconds)
    }

    @Test fun `a kept last rest counts down before the plan is complete`() {
        val recorder = controller()
        recorder.startPlanRecording(intervals(keepLastRest = true), calisthenics)
        recorder.skipPlanStep()

        advanceSeconds(21)

        val resting = recorder.state.value
        assertEquals(ActivityRecordingStatus.RESTING, resting.status)
        assertFalse(resting.isPlanComplete)
        assertNull(resting.currentPlanStep)
        assertEquals(10L, resting.repetitionRestSeconds)
        assertNotNull(resting.restEndTime())

        advanceSeconds(11)

        val done = recorder.state.value
        assertTrue(done.isPlanComplete)
        assertEquals(ActivityRecordingStatus.RECORDING, done.status)
        assertNull(done.restStartedAt)
        assertNull(done.currentSetStartedAt)
        assertEquals(1, done.repetitionSets.size)
    }

    @Test fun `a kept last rest that ran out while the process was dead completes the plan`() {
        val first = controller()
        first.startPlanRecording(intervals(keepLastRest = true), calisthenics)
        first.skipPlanStep()
        first.completeCurrentPlanStep()
        assertFalse(first.state.value.isPlanComplete)

        val restored = restoredAfterResting(seconds = 10)

        assertTrue(restored.state.value.isPlanComplete)
        assertEquals(10L, restored.finishRecording()!!.repetitionSets.single().restSeconds)
    }

    @Test fun `a kept last rest goes on after a process death, and finishing during it records the rest taken so far`() {
        val first = controller()
        first.startPlanRecording(intervals(keepLastRest = true), calisthenics)
        first.skipPlanStep()
        first.completeCurrentPlanStep()

        val restored = restoredAfterResting(seconds = 4)
        assertEquals(ActivityRecordingStatus.RESTING, restored.state.value.status)
        assertFalse(restored.state.value.isPlanComplete)

        assertEquals(4L, restored.finishRecording()!!.repetitionSets.single().restSeconds)
    }

    @Test fun `a kept last rest can be skipped, and back reopens the last step`() {
        val recorder = controller()
        recorder.startPlanRecording(intervals(keepLastRest = true), calisthenics)
        recorder.skipPlanStep()
        recorder.completeCurrentPlanStep()

        recorder.undoPlanStep()
        assertEquals(1, recorder.state.value.planStepIndex)
        assertEquals(ActivityRecordingStatus.RECORDING, recorder.state.value.status)
        assertTrue(recorder.state.value.repetitionSets.isEmpty())

        recorder.completeCurrentPlanStep()
        recorder.startNextRepetitionSet()
        assertTrue(recorder.state.value.isPlanComplete)

        recorder.undoPlanStep()
        assertFalse(recorder.state.value.isPlanComplete)
        assertEquals(1, recorder.state.value.planStepIndex)
        assertNotNull(recorder.state.value.planStepRemaining())
        recorder.finishRecording()
    }

    @Test fun `skipping the last step ends the plan, and keeps the rest before it only when the plan keeps its last`() {
        fun restBeforeASkippedLastStep(keepLastRest: Boolean): Long {
            val first = controller()
            first.startPlanRecording(intervals(keepLastRest), calisthenics)
            first.completeCurrentPlanStep()
            val recorder = restoredAfterResting(seconds = 10)
            assertEquals(1, recorder.state.value.planStepIndex)

            recorder.skipPlanStep()

            assertTrue(recorder.state.value.isPlanComplete)
            return recorder.finishRecording()!!.repetitionSets.single().restSeconds
        }

        assertEquals(10L, restBeforeASkippedLastStep(keepLastRest = true))
        assertEquals(0L, restBeforeASkippedLastStep(keepLastRest = false))
    }
}
