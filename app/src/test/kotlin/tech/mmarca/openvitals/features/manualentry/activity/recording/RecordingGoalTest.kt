package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingGoalTest {
    private val start = Instant.parse("2026-12-09T10:00:00Z")

    private fun state(goal: String?, distance: Double = 0.0) = ActivityRecordingState(
        status = ActivityRecordingStatus.RECORDING, startTime = start, distanceMeters = distance, goal = goal,
    )

    @Test
    fun `a time goal reads moving time`() {
        assertEquals(50, state("time:1800").goalPercent(start.plusSeconds(900)))
        assertFalse(state("time:1800").goalReached(start.plusSeconds(1799)))
        assertTrue(state("time:1800").goalReached(start.plusSeconds(1800)))
    }

    @Test
    fun `a distance goal reads metres`() {
        assertEquals(50, state("distance:5000", 2500.0).goalPercent(start.plusSeconds(60)))
        assertTrue(state("distance:5000", 5000.0).goalReached(start.plusSeconds(60)))
    }

    @Test
    fun `no or unknown goal gives nothing`() {
        assertNull(state(null).goalPercent(start))
        assertNull(state("zone:2").goalPercent(start))
        assertFalse(state("nonsense").goalReached(start.plusSeconds(9999)))
    }
}

class RecordingGoalNoteTest {
    private val start = Instant.parse("2026-12-09T10:00:00Z")
    private fun state(goal: String?) = ActivityRecordingState(status = ActivityRecordingStatus.RECORDING, startTime = start, goal = goal)

    @Test
    fun `the note says reached or not, in the watch's words`() {
        assertEquals("Goal 30 min, reached", state("time:1800").goalNote(start.plusSeconds(1900)))
        assertEquals("Goal 30 min, not reached", state("time:1800").goalNote(start.plusSeconds(600)))
        assertNull(state(null).goalNote(start))
    }
}

class RecordingGoalMoreTest {
    private val start = Instant.parse("2026-12-09T10:00:00Z")

    @Test
    fun `an interval walks work and rest and ends on the last work`() {
        val goal = RecordingGoal.Interval(60, 30, 2)
        assertEquals(150, goal.totalSeconds)
        assertEquals(RecordingGoal.Interval.Phase(true, 1, 60, false), goal.phaseAt(0))
        assertEquals(RecordingGoal.Interval.Phase(false, 1, 30, false), goal.phaseAt(60))
        assertEquals(RecordingGoal.Interval.Phase(true, 2, 60, false), goal.phaseAt(90))
        assertTrue(goal.phaseAt(150).done)
        assertEquals(goal, RecordingGoal.fromId(goal.id))
    }

    @Test
    fun `a pace goal says how far ahead of the plan`() {
        val goal = RecordingGoal.Pace(10_000, 3_000)
        val state = ActivityRecordingState(status = ActivityRecordingStatus.RECORDING, startTime = start, distanceMeters = 1000.0, goal = goal.id)
        assertEquals(30, goal.aheadSeconds(state, start.plusSeconds(270)))
        assertEquals(goal, RecordingGoal.fromId(goal.id))
        assertNull(RecordingGoal.fromId("interval:60:0:2"))
    }
}

class RecordingGoalZoneTest {
    @Test
    fun `a zone goal carries its bounds and reads back`() {
        val goal = RecordingGoal.Zone(2, 120, 139)
        assertEquals(goal, RecordingGoal.fromId(goal.id))
        assertNull(RecordingGoal.fromId("zone:2:140:120"))
        assertNull(RecordingGoal.fromId("zone:9:120:139"))
    }
}

class RecordingGoalCaloriesTest {
    private val start = Instant.parse("2026-12-09T10:00:00Z")

    @Test
    fun `a calorie goal reads the service's estimate and has none before it`() {
        val base = ActivityRecordingState(status = ActivityRecordingStatus.RECORDING, startTime = start, goal = "calories:400")
        assertNull(base.goalPercent(start))
        assertEquals(50, base.copy(goalKcal = 200.0).goalPercent(start))
        assertEquals(RecordingGoal.Calories(400), RecordingGoal.fromId("calories:400"))
    }
}
