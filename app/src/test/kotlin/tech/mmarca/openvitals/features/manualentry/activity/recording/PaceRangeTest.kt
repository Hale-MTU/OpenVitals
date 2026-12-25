package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

class PaceRangeTest {
    private val range = PaceRange(300, 360, false)
    private fun at(second: Long) = Instant.EPOCH.plusSeconds(second)

    /** At [second], with a fix each second and a point every [leg] seconds; auto-idle is on, as by default. */
    private fun state(second: Long, speed: Double, leg: Long = 1): ActivityRecordingState {
        val last = second - second % leg
        return ActivityRecordingState(
            status = ActivityRecordingStatus.RECORDING,
            startTime = at(0),
            gpsStatus = ActivityGpsStatus.FIX,
            autoIdleEnabled = true,
            lastMovementAt = at(last),
            lastLocationTime = at(second),
            currentSpeedMetersPerSecond = speed,
            goal = range.id,
            points = listOf(last - leg, last).filter { it >= 0 }.map { ExerciseRoutePoint(at(it), 0.0, 0.0, null, 3.0, null) },
        )
    }

    private class Cues {
        val given = mutableListOf<Pair<Long, RecordingGoalCue>>()
        var second = 0L
        val coach = RecordingGoalCoach({ _, _ -> null }, {}, { error("no finish line") }, { given += second to it })

        fun tick(at: Long, state: ActivityRecordingState, now: Instant = Instant.EPOCH.plusSeconds(at)) {
            second = at
            coach.tick(state, now)
        }
    }

    @Test fun `leaving the range is cued once, on either side`() {
        val cues = Cues()
        for (second in 1L..20L) cues.tick(second, state(second, 4.0))
        cues.tick(21, state(21, 3.0))
        for (second in 22L..45L) cues.tick(second, state(second, 2.0))
        assertEquals(listOf(10L to RecordingGoalCue.PACE_FAST, 31L to RecordingGoalCue.PACE_SLOW), cues.given)
    }

    @Test fun `a pause, weak GPS, a gap and a stop start the ten seconds again, and do not repeat a cue`() {
        for (interrupted in listOf<(ActivityRecordingState) -> ActivityRecordingState>(
            { it.copy(status = ActivityRecordingStatus.PAUSED) },
            { it.copy(gpsStatus = ActivityGpsStatus.POOR_ACCURACY) },
            { it.copy(routeBreakIndexes = listOf(1)) },
            { it.copy(currentSpeedMetersPerSecond = Double.NaN) },
        )) {
            val cues = Cues()
            for (second in 1L..60L) {
                val running = state(second, 4.0)
                cues.tick(second, if (second == 7L || second == 30L) interrupted(running) else running)
            }
            assertEquals(listOf(17L to RecordingGoalCue.PACE_FAST), cues.given)
        }
    }

    @Test fun `points further apart than the idle timeout still give a pace`() {
        val cues = Cues()
        // 50 m in 24 s is 8:00 per kilometer.
        for (second in 1L..100L) cues.tick(second, state(second, 50.0 / 24, leg = 24))
        assertEquals(1, cues.given.size)
        assertEquals(RecordingGoalCue.PACE_SLOW, cues.given.single().second)
        assertEquals(PaceBand.SLOW, range.band(state(47, 50.0 / 24, leg = 24)))
    }

    @Test fun `a pace is not kept while the runner stands`() {
        val moving = state(6, 3.0)
        assertEquals(PaceBand.INSIDE, range.band(moving.copy(lastLocationTime = at(16))))
        assertNull(range.band(moving.copy(lastLocationTime = at(17))))
        assertNull(range.band(moving.copy(lastLocationTime = null)))
    }

    @Test fun `a gap between fixes starts the count again, and so does the leg across an interruption`() {
        val gap = Cues()
        for (second in (1L..6L) + (13L..40L)) gap.tick(second, state(second, if (second <= 6) 3.0 else 4.0))
        assertEquals(listOf(23L to RecordingGoalCue.PACE_FAST), gap.given)

        val weak = Cues()
        for (second in 1L..30L) {
            val running = state(second, 4.0, leg = 4)
            weak.tick(second, if (second == 10L) running.copy(gpsStatus = ActivityGpsStatus.POOR_ACCURACY) else running)
        }
        // The leg from 8 to 12 does not count: 12 is where the ten seconds begin.
        assertEquals(listOf(24L to RecordingGoalCue.PACE_FAST), weak.given)
    }

    @Test fun `crossing the range allows the same cue again`() {
        val cues = Cues()
        for (second in 1L..40L) cues.tick(second, state(second, if (second in 15L..16L) 2.0 else 4.0))
        assertEquals(listOf(10L to RecordingGoalCue.PACE_FAST, 26L to RecordingGoalCue.PACE_FAST), cues.given)
    }

    @Test fun `the phone's clock may be ahead of GPS time or behind it`() {
        for (offsetMillis in listOf(-4_000L, -200L, 6_000L)) {
            val cues = Cues()
            for (second in 1L..40L) cues.tick(second, state(second, 4.0), at(second).plusMillis(offsetMillis))
            assertEquals(listOf(10L to RecordingGoalCue.PACE_FAST), cues.given)
        }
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
        assertEquals(PaceBand.INSIDE, goal.band(state(1, MetersPerMile / 480.0)))
    }
}
