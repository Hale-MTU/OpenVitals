package tech.mmarca.openvitals.features.manualentry.activity.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingStartMode

class ActivityRecordingStartGateTest {
    @Test fun `countdown requires a fresh fix on or after the deadline`() {
        val gate = ActivityRecordingStartGate(ActivityRecordingStartMode.Countdown(5), armedAtMillis = 1_000L)
        assertFalse(gate.accepts(1_100L, 900L, null))
        assertFalse(gate.accepts(6_001L, 5_990L, null))
        assertFalse(gate.accepts(6_001L, null, null))
        assertFalse(gate.accepts(8_000L, 8_100L, null))
        assertTrue(gate.accepts(6_001L, 6_000L, null))
    }

    @Test fun `one and 120 second countdowns each get a full GPS wait`() {
        for (seconds in listOf(1, 120)) {
            val gate = ActivityRecordingStartGate(ActivityRecordingStartMode.Countdown(seconds), armedAtMillis = 1_000L)
            val deadline = 1_000L + seconds * 1_000L
            val expiry = deadline + 120_000L
            assertEquals(deadline, gate.countdownUntilMillis)
            assertFalse(gate.accepts(deadline, deadline - 1L, null))
            assertTrue(gate.accepts(deadline, deadline, null))
            assertFalse(gate.accepts(deadline + 3_001L, deadline, null))
            assertFalse(gate.accepts(deadline, deadline + 1L, null))
            assertTrue(gate.accepts(expiry - 1L, expiry - 1L, null))
            assertTrue(gate.expired(expiry))
            assertFalse(gate.accepts(expiry, expiry - 1L, null))
        }
        for (seconds in listOf(Int.MIN_VALUE, 0, 121, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { ActivityRecordingStartMode.Countdown(seconds) }
        }
    }

    @Test fun `countdown visibly changes to waiting for GPS at zero`() {
        val state = ActivityRecordingState(armedStartMode = ActivityRecordingStartMode.Countdown(7), startCountdownUntilMillis = 8_000L)
        assertEquals(1, state.startSecondsRemaining(7_999L))
        assertEquals(R.string.recording_start_countdown, state.armedStartStatus(7_999L))
        assertEquals(0, state.startSecondsRemaining(8_000L))
        assertEquals(R.string.activity_entry_recording_waiting_for_gps, state.armedStartStatus(8_000L))
    }

    @Test fun `movement needs continuous trustworthy evidence after arming`() {
        val gate = ActivityRecordingStartGate(ActivityRecordingStartMode.Movement, armedAtMillis = 1L)
        fun fix(time: Long, speed: Double) = RecordingMotionFix(time, 1.0, 1.0, 4.0, speed, 0.2)
        assertFalse(gate.accepts(1_000L, 1_000L, fix(1_000L, 1.5)))
        assertFalse(gate.accepts(2_000L, 2_000L, fix(2_000L, 0.9)))
        assertFalse(gate.accepts(3_000L, 3_000L, fix(3_000L, 1.5)))
        assertFalse(gate.accepts(8_000L, 8_000L, fix(8_000L, 1.5)))
        assertTrue(gate.accepts(11_000L, 11_000L, fix(11_000L, 1.5)))
    }

    @Test fun `GPS-ready will not fire from an expired wait or a pre-arm fix`() {
        val gate = ActivityRecordingStartGate(ActivityRecordingStartMode.GpsReady, armedAtMillis = 1_000L)
        assertFalse(gate.accepts(1_100L, 1_000L, null))
        assertTrue(gate.accepts(1_100L, 1_050L, null))
        assertFalse(gate.accepts(121_000L, 121_000L, null))
    }
}
