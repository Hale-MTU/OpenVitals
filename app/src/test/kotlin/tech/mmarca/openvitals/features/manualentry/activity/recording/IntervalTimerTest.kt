package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntervalTimerTest {
    private val start = Instant.parse("2026-03-01T10:00:00Z")

    @Test fun classicIncludesTheEighthRestAndOldGoalsStillEndOnWork() {
        val old = RecordingGoal.fromId("interval:20:10:8") as RecordingGoal.Interval
        assertEquals(230, old.totalSeconds)
        assertTrue(old.phaseAt(230).done)
        assertEquals(240, ClassicTabata.totalSeconds)
        assertEquals(IntervalPhase(IntervalPart.WORK, 8, 1), ClassicTabata.phaseAt(229))
        assertEquals(IntervalPhase(IntervalPart.REST, 8, 10), ClassicTabata.phaseAt(230))
        assertFalse(ClassicTabata.phaseAt(239).done)
        assertTrue(ClassicTabata.phaseAt(240).done)
        assertEquals(120, StarterTabata.totalSeconds)
    }

    @Test fun aSetBreakReplacesTheOrdinaryRestAndTheCooldownIsLast() {
        val timer = DoubleTabata.copy(warmup = 5, rounds = 2, recovery = 7, cooldown = 4)
        assertEquals(126, timer.totalSeconds)
        assertEquals(IntervalPart.WARMUP, timer.phaseAt(0).part)
        assertEquals(IntervalPhase(IntervalPart.WORK, 1, 20), timer.phaseAt(5))
        assertEquals(IntervalPhase(IntervalPart.RECOVERY, 2, 7), timer.phaseAt(55))
        assertEquals(IntervalPhase(IntervalPart.WORK, 1, 20, 2), timer.phaseAt(62))
        assertEquals(IntervalPhase(IntervalPart.REST, 2, 10, 2), timer.phaseAt(112))
        assertEquals(IntervalPhase(IntervalPart.COOLDOWN, 2, 4, 2), timer.phaseAt(122))
        assertTrue(timer.phaseAt(126).done)
        assertEquals(timer, RecordingGoal.fromId(timer.id))
    }

    @Test fun aPausedTimerNeitherRunsBackwardsNorCountsThePauseTwice() {
        val paused = ActivityRecordingState(
            startTime = start, status = ActivityRecordingStatus.PAUSED,
            totalPausedMillis = 5_000, pausedStartedAt = start.plusSeconds(19), goal = ClassicTabata.id,
        )
        val later = start.plusSeconds(100)
        assertEquals(14L, paused.intervalClock(later).seconds)
        assertEquals(14L, paused.copy(endTime = later).intervalClock(later).seconds)
        val resumed = paused.copy(status = ActivityRecordingStatus.RECORDING, pausedStartedAt = null, totalPausedMillis = 86_000)
        assertEquals(14L, resumed.intervalClock(later).seconds)
        assertEquals(20L, resumed.intervalClock(later.plusSeconds(6)).seconds)
    }

    @Test fun noRestStillCuesEveryRoundAndSpeechCanRunWithoutVibration() {
        val timer = ClassicTabata.copy(workSeconds = 3, restSeconds = 0, rounds = 2, vibrate = false, speak = true)
        val state = ActivityRecordingState(startTime = start, status = ActivityRecordingStatus.RECORDING, goal = timer.id)
        val phases = mutableListOf<IntervalPart>()
        val reached = mutableListOf<Instant>()
        val coach = RecordingGoalCoach({ _, _ -> null }, {}, { reached += it }, { error("unexpected vibration") }, { phases += it })
        for (second in listOf(0L, 1L, 3L, 4L, 6L, 7L)) {
            coach.tick(state.copy(goalReachedAt = reached.firstOrNull()), start.plusSeconds(second))
        }
        assertEquals(listOf(IntervalPart.WORK, IntervalPart.WORK, IntervalPart.DONE), phases)
        assertEquals(listOf(start.plusSeconds(6)), reached)
    }

    @Test fun rejectInvalidTimersBeforeDoingArithmetic() {
        for (bad in listOf("interval:0:1:1", "interval:2147483647:10:1", "interval:20:10:8:1",
            "interval:20:10:8:0:0:0:0:3", "interval:20:10:8:2:0:-1:0:3", "interval:20:10:8:2:0:1:0:9")) {
            assertNull(RecordingGoal.fromId(bad))
        }
    }
}
