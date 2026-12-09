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
