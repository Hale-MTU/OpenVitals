package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

class PaceRangeTest {
    private val range = PaceRange(300, 360, false)
    private fun at(second: Long) = Instant.EPOCH.plusSeconds(second)

    private fun state(second: Long, speed: Double) = ActivityRecordingState(
        status = ActivityRecordingStatus.RECORDING,
        startTime = at(0),
        gpsStatus = ActivityGpsStatus.FIX,
        currentSpeedMetersPerSecond = speed,
        goal = range.id,
        points = listOf(second - 1, second).map { ExerciseRoutePoint(at(it), 0.0, 0.0, null, 3.0, null) },
    )

    @Test fun `leaving the range is cued once, and a fix that repeats is not evidence`() {
        val cues = mutableListOf<RecordingGoalCue>()
        val coach = RecordingGoalCoach({ _, _ -> null }, {}, { error("no finish line") }, { cues += it })
        coach.tick(state(1, 4.0), at(1))
        coach.tick(state(1, 4.0), at(11))
        assertEquals(emptyList<RecordingGoalCue>(), cues)
        coach.tick(state(11, 4.0), at(11))
        coach.tick(state(15, 4.0), at(15))
        coach.tick(state(16, 3.0), at(16))
        coach.tick(state(17, 2.0), at(17))
        coach.tick(state(25, 2.0), at(25))
        coach.tick(state(27, 2.0), at(27))
        assertEquals(listOf(RecordingGoalCue.PACE_FAST, RecordingGoalCue.PACE_SLOW), cues)
    }

    @Test fun `a gap, an old fix and a pause start the count again`() {
        val tracker = PaceRangeCues()
        val current = state(6, 4.0)
        for (invalid in listOf(
            current.copy(status = ActivityRecordingStatus.PAUSED),
            current.copy(gpsStatus = ActivityGpsStatus.POOR_ACCURACY),
            current.copy(routeBreakIndexes = listOf(1)),
            current.copy(currentSpeedMetersPerSecond = Double.NaN),
        )) {
            tracker.reset()
            assertNull(tracker.observe(range, state(1, 4.0), at(1)))
            assertNull(tracker.observe(range, invalid, at(6)))
            assertNull(tracker.observe(range, state(11, 4.0), at(11)))
        }
        assertNull(range.band(current, at(37)))
    }

    @Test fun `a phone clock a little behind GPS time does not start the count again`() {
        val tracker = PaceRangeCues()
        assertNull(tracker.observe(range, state(1, 4.0), at(1)))
        assertEquals(RecordingGoalCue.PACE_FAST, tracker.observe(range, state(11, 4.0), at(11)))
        assertNull(tracker.observe(range, state(12, 4.0), at(12).minusMillis(200)))
        assertNull(tracker.observe(range, state(23, 4.0), at(23)))
    }

    @Test fun `points as far apart as the widest recording interval still give a pace`() {
        val points = listOf(0L, 24L, 48L).map { ExerciseRoutePoint(at(it), 0.0, 0.0, null, 3.0, null) }
        val tracker = PaceRangeCues()
        // 50 m in 24 s is 8:00 per kilometer.
        val slow = state(24, 50.0 / 24)
        assertNull(tracker.observe(range, slow.copy(points = points.take(2)), at(24)))
        assertEquals(RecordingGoalCue.PACE_SLOW, tracker.observe(range, slow.copy(points = points), at(48)))
    }

    @Test fun `the bounds never cross and keep their unit`() {
        assertNull(RecordingGoal.fromId("range:400:300:km"))
        assertNull(RecordingGoal.fromId("range:300:300:mi"))
        assertNull(RecordingGoal.fromId("range:300:320:other"))
        val kind = recordingGoalKinds(true, miles = true).single { it.key == "range" }
        val goal = PaceRange(475, 480, true)
        assertEquals(goal, kind.stepped(goal, 0, 1))
        assertEquals(goal, kind.stepped(goal, 1, -1))
        assertEquals(goal, RecordingGoal.fromId(goal.id))
        assertEquals("7:55–8:00 min/mi", goal.rangeLabel())
        assertEquals(PaceBand.INSIDE, goal.band(state(1, MetersPerMile / 480.0), at(1)))
    }
}
