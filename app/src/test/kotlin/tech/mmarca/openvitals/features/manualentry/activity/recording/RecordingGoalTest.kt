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

class RecordingGoalVerdictTest {
    private val start = Instant.parse("2026-12-09T10:00:00Z")

    private fun state(goal: String, distance: Double = 0.0, reachedAt: Instant? = null) = ActivityRecordingState(
        status = ActivityRecordingStatus.RECORDING, startTime = start, distanceMeters = distance, goal = goal,
        goalReachedAt = reachedAt,
    )

    @Test
    fun `a pace goal is met only when the distance came within the time`() {
        val goal = RecordingGoal.Pace(5_000, 25 * 60).id

        assertTrue(state(goal, 5_000.0).goalReached(start.plusSeconds(24 * 60)))
        assertFalse(state(goal, 5_000.0).goalReached(start.plusSeconds(40 * 60)))
        assertEquals("Goal 5 km in 25 min, not reached", state(goal, 5_000.0).goalNote(start.plusSeconds(40 * 60)))
    }

    @Test
    fun `a goal met once stays met, though the run goes on past its time`() {
        val goal = RecordingGoal.Pace(5_000, 25 * 60).id
        val met = state(goal, 6_000.0, reachedAt = start.plusSeconds(24 * 60))

        assertEquals("Goal 5 km in 25 min, reached", met.goalNote(start.plusSeconds(31 * 60)))
    }

    @Test
    fun `a zone goal's note has no verdict, the time in the zone gives it`() {
        val zone = state(RecordingGoal.Zone(2, 114, 127).id)

        assertEquals("Goal stay in zone 2", zone.goalNote(start.plusSeconds(45 * 60)))
        assertFalse(zone.goalReached(start.plusSeconds(45 * 60)))
    }

    @Test
    fun `an interval's clock runs on while the runner stands, as auto-idle does not`() {
        val goal = RecordingGoal.Interval(240, 180, 4)
        // Moved last at 4:00, idle after 10 s: moving time stops at 4:10, the interval clock does not.
        val standing = state(goal.id).copy(
            autoIdleEnabled = true,
            autoIdleTimeoutMillis = 10_000L,
            lastMovementAt = start.plusSeconds(240),
        )
        val now = start.plusSeconds(400)

        assertEquals(400L, standing.intervalClock(now).seconds)
        assertEquals(RecordingGoal.Interval.Phase(false, 1, 20, false), goal.phaseAt(standing.intervalClock(now).seconds))
    }

    @Test
    fun `a manual pause holds an interval's clock where it stopped, and never runs it backwards`() {
        val goal = RecordingGoal.Interval(60, 30, 2)
        val paused = state(goal.id).copy(
            status = ActivityRecordingStatus.PAUSED,
            pausedStartedAt = start.plusSeconds(30),
        )

        assertEquals(30L, paused.intervalClock(start.plusSeconds(31)).seconds)
        assertEquals(30L, paused.intervalClock(start.plusSeconds(600)).seconds)
        // Finished while paused: the pause still runs to the end, and still counts once.
        assertEquals(30L, paused.copy(endTime = start.plusSeconds(90)).intervalClock(start.plusSeconds(600)).seconds)
    }

    @Test
    fun `notes typed before the recording keep their place above the goal`() {
        assertEquals("Easy one\n\nGoal 30 min, reached", notesWithGoal(" Easy one ", "Goal 30 min, reached"))
        assertEquals("Goal 30 min, reached", notesWithGoal("", "Goal 30 min, reached"))
        assertEquals("Easy one", notesWithGoal("Easy one", null))
    }
}

class RecordingGoalKindTest {
    private fun keys(gps: Boolean, choices: RecordingGoalChoices) = recordingGoalKinds(gps, choices).map { it.key }

    @Test
    fun `distance and pace need a route, energy a weight, a zone the profile's bounds`() {
        assertEquals(listOf("time", "interval"), keys(false, RecordingGoalChoices()))
        assertEquals(
            listOf("zone", "time", "distance", "pace", "range", "calories", "interval"),
            keys(true, RecordingGoalChoices(listOf(RecordingGoal.Zone(2, 114, 127)), calories = true)),
        )
    }

    @Test
    fun `a kind reads its goal as field values and builds it back`() {
        val kinds = recordingGoalKinds(true, RecordingGoalChoices(listOf(RecordingGoal.Zone(2, 114, 127), RecordingGoal.Zone(3, 128, 140)), calories = true))
        val goals = listOf(
            RecordingGoal.Time(45 * 60L), RecordingGoal.Distance(10_000), RecordingGoal.Pace(10_000, 50 * 60),
            RecordingGoal.Calories(600), RecordingGoal.Interval(30, 90, 10), RecordingGoal.Zone(3, 128, 140), PaceRange(280, 320, false),
        )
        for (goal in goals) {
            val kind = kinds.single { it.valuesOf(goal) != null }
            assertEquals(goal, kind.goalOf(kind.valuesOf(goal)!!))
            assertTrue(kinds.filter { it !== kind }.all { it.valuesOf(goal) == null })
        }
    }

    @Test
    fun `a zone set before the bounds changed is offered with the new bounds`() {
        val zone = recordingGoalKinds(false, RecordingGoalChoices(listOf(RecordingGoal.Zone(2, 120, 134), RecordingGoal.Zone(3, 135, 150)))).first()
        assertEquals(RecordingGoal.Zone(3, 135, 150), zone.goalSetTo("zone:3:128:140"))
        assertEquals(RecordingGoal.Zone(2, 120, 134), zone.goalSetTo(null))
    }

    @Test
    fun `a step moves one number and stops at its bounds`() {
        val interval = recordingGoalKinds(false).single { it.key == "interval" }
        assertEquals(RecordingGoal.Interval(60, 65, 8), interval.stepped(RecordingGoal.Interval(60, 60, 8), index = 1, steps = 1))
        // Sprints of 25 s with 10 s of walking.
        val sprints = interval.stepped(interval.stepped(interval.default, index = 0, steps = -7), index = 1, steps = -10)
        assertEquals(RecordingGoal.Interval(25, 10, 8), sprints)
        assertEquals(RecordingGoal.Interval(5, 5, 8), interval.stepped(RecordingGoal.Interval(5, 5, 8), index = 0, steps = -1))
        assertEquals(RecordingGoal.Interval(60, 60, 1), interval.stepped(RecordingGoal.Interval(60, 60, 1), index = 2, steps = -1))
    }
}
