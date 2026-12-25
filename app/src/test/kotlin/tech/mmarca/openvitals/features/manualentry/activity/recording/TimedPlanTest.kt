package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.openvitals.domain.model.recoveryTestWindowFor

/** Two rounds of 25 seconds running and 10 seconds rest, then 60 seconds walking. */
class TimedPlanTest {
    private val run = ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING
    private val walk = ExerciseSegment.EXERCISE_SEGMENT_TYPE_WALKING
    private val rest = ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST
    private val pause = ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE

    private fun at(second: Long): Instant = Instant.parse("2026-12-24T10:00:00Z").plusSeconds(second)

    private fun step(type: Int, seconds: Long, restSeconds: Long, round: Int, rounds: Int) = ActivityPlanRunStep(
        segmentType = type, label = null, goalKind = ActivityPlanGoalKind.SECONDS, goalValue = seconds,
        restSeconds = restSeconds, blockIndex = 0, round = round, rounds = rounds,
    )

    private val state = ActivityRecordingState(
        status = ActivityRecordingStatus.RECORDING,
        recordingKind = ActivityRecordingKind.GPS_ROUTE,
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        motionPauseEnabled = true,
        startTime = at(0),
        planSteps = listOf(step(run, 25, 10, 1, 2), step(run, 25, 10, 2, 2), step(walk, 60, 0, 1, 1)),
    )

    /** Paused from second 30 to 50: five seconds into the first rest. */
    private val pausedOnce = state.copy(
        pauseIntervals = listOf(ActivityPauseInterval(at(30), at(50))),
        totalPausedMillis = 20_000L,
    )

    private fun ActivityRecordingState.ran(end: Long) = timedPlanSegments(at(end))
        .map { Triple(it.segmentType, it.startTime.epochSecond - at(0).epochSecond, it.endTime.epochSecond - at(0).epochSecond) }

    @Test fun `the clock says which step or rest runs`() {
        val plan = requireNotNull(state.timedPlan)
        assertEquals(listOf(25L, 35L, 60L, 70L, 130L), plan.parts.map { it.endSecond })
        assertEquals(0 to false, plan.partAt(24)?.let { it.stepIndex to it.isRest })
        assertEquals(0 to true, plan.partAt(25)?.let { it.stepIndex to it.isRest })
        assertEquals(1 to false, plan.partAt(35)?.let { it.stepIndex to it.isRest })
        assertNull(plan.partAt(130))
        assertFalse(state.goalReached(at(129)))
        assertTrue(state.goalReached(at(130)))
        assertNull(state.goalNote(at(130)))
    }

    @Test fun `each step and rest is cued once as it begins, and the end once`() {
        val heard = mutableListOf<Pair<Long, Boolean?>>()
        var second = 0L
        var reachedAt: Instant? = null
        val coach = RecordingGoalCoach({ _, _ -> null }, {}, { reachedAt = it }, { error("not a plan's cue") }) { _, part ->
            heard += second to part?.isRest
        }
        while (second <= 160) {
            // The pause stops the plan's clock with it.
            val now = if (second in 30L..49L) {
                state.copy(status = ActivityRecordingStatus.PAUSED, pausedStartedAt = at(30))
            } else if (second >= 50) pausedOnce else state
            coach.tick(now.copy(goalReachedAt = reachedAt), at(second))
            second++
        }
        assertEquals(listOf(0L to false, 25L to true, 55L to false, 80L to true, 90L to false, 150L to null), heard)
    }

    @Test fun `each step, rest and pause is saved as it ran`() {
        assertEquals(
            listOf(
                Triple(run, 0L, 25L), Triple(rest, 25L, 30L), Triple(pause, 30L, 50L), Triple(rest, 50L, 55L),
                Triple(run, 55L, 80L), Triple(rest, 80L, 90L), Triple(walk, 90L, 150L),
            ),
            pausedOnce.ran(200),
        )
        // Finished in the second run.
        assertEquals(listOf(Triple(run, 0L, 25L), Triple(rest, 25L, 35L), Triple(run, 35L, 40L)), state.ran(40))
        // Finished during a pause, and one after the plan was over.
        assertEquals(
            listOf(Triple(run, 0L, 20L), Triple(pause, 20L, 90L)),
            state.copy(status = ActivityRecordingStatus.PAUSED, pausedStartedAt = at(20)).ran(90),
        )
        assertEquals(
            Triple(pause, 140L, 145L),
            state.copy(pauseIntervals = listOf(ActivityPauseInterval(at(140), at(145)))).ran(200).last(),
        )
    }

    @Test fun `a run that ends in a long rest is not a recovery test`() {
        fun window(end: Long, vararg steps: ActivityPlanRunStep) = recoveryTestWindowFor(
            ExerciseData(
                id = "run", title = null, exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                startTime = at(0), endTime = at(end), durationMs = end * 1_000, source = "openvitals",
                segments = state.copy(planSteps = steps.toList()).timedPlanSegments(at(end))
                    .map { ExerciseSegmentData(it.startTime, it.endTime, it.segmentType, it.repetitions) },
            ),
        )
        val work = step(run, 180, 120, 1, 2)
        // Finished 100 seconds into the first rest, and just after a last rest the plan keeps.
        assertNull(window(280, work, work))
        assertNull(window(605, work, work))
    }

    @Test fun `auto-pause stays off, and a set-based recording keeps its own run`() {
        assertFalse(state.canObserveRecordingMotion)
        assertTrue(state.copy(planSteps = emptyList()).canObserveRecordingMotion)
        val sets = state.copy(recordingKind = ActivityRecordingKind.REPETITION)
        assertNull(sets.timedPlan)
        assertTrue(sets.isPlanRun)
        assertTrue(sets.timedPlanSegments(at(60)).isEmpty())
    }
}
