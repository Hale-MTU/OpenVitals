package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingGoalCoachTest {
    private val start = Instant.parse("2026-12-09T10:00:00Z")
    private val cues = mutableListOf<RecordingGoalCue>()
    private val published = mutableListOf<Double>()
    private val reached = mutableListOf<Instant>()
    private var estimate: Double? = null

    private val coach = RecordingGoalCoach(
        estimateKcal = { _, _ -> estimate },
        publishKcal = { published += it },
        markReached = { reached += it },
        cue = { cues += it },
    )

    private fun state(goal: String, goalKcal: Double? = null, bpm: Long? = null, reachedAt: Instant? = null) =
        ActivityRecordingState(
            status = ActivityRecordingStatus.RECORDING, startTime = start, goal = goal,
            goalKcal = goalKcal, currentHeartRateBpm = bpm, goalReachedAt = reachedAt,
        )

    @Test
    fun `an energy estimate is published when its kilocalorie moves, not on every tick`() {
        estimate = 120.2
        coach.tick(state("calories:400"), start.plusSeconds(600))
        coach.tick(state("calories:400", goalKcal = 120.2), start.plusSeconds(601))
        estimate = 121.4
        coach.tick(state("calories:400", goalKcal = 120.2), start.plusSeconds(602))

        assertEquals(listOf(120.2, 121.4), published)
    }

    @Test
    fun `a goal met is cued once, and not again once its time is kept`() {
        coach.tick(state("time:60"), start.plusSeconds(61))
        coach.tick(state("time:60", reachedAt = start.plusSeconds(61)), start.plusSeconds(62))

        assertEquals(listOf(RecordingGoalCue.REACHED), cues)
        assertEquals(listOf(start.plusSeconds(61)), reached)
    }

    @Test
    fun `each interval phase is cued as it begins`() {
        val goal = RecordingGoal.Interval(60, 30, 2).id
        listOf(0L, 30L, 60L, 75L, 90L).forEach { coach.tick(state(goal), start.plusSeconds(it)) }

        assertEquals(
            listOf(RecordingGoalCue.INTERVAL_WORK, RecordingGoalCue.INTERVAL_EASY, RecordingGoalCue.INTERVAL_WORK),
            cues,
        )
    }

    @Test
    fun `a heart rate out of the zone is nudged after a while, once until it is back`() {
        val goal = RecordingGoal.Zone(2, 120, 139).id
        coach.tick(state(goal, bpm = 150), start)
        coach.tick(state(goal, bpm = 150), start.plusSeconds(10))
        coach.tick(state(goal, bpm = 150), start.plusSeconds(16))
        coach.tick(state(goal, bpm = 150), start.plusSeconds(40))
        coach.tick(state(goal, bpm = 130), start.plusSeconds(41))
        coach.tick(state(goal, bpm = 110), start.plusSeconds(42))
        coach.tick(state(goal, bpm = 110), start.plusSeconds(58))

        assertEquals(listOf(RecordingGoalCue.ZONE_HIGH, RecordingGoalCue.ZONE_LOW), cues)
    }

    @Test
    fun `nothing is cued while paused`() {
        coach.tick(state("time:60").copy(status = ActivityRecordingStatus.PAUSED), start.plusSeconds(120))

        assertEquals(emptyList<RecordingGoalCue>(), cues)
    }
}
