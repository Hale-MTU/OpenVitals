package tech.mmarca.openvitals.features.manualentry.activity.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openvitals.domain.preferences.RecordingPaceBounds
import tech.mmarca.openvitals.domain.preferences.UnitSystem

class FreeRunPaceTrackerTest {
    @Test fun `free-run warnings require sustained fresh GPS and do not replay after a stop`() {
        val tracker = FreeRunPaceTracker()
        val config = RecordingPaceBounds.create(240, 360, UnitSystem.METRIC)
        fun fix(second: Long, speed: Double = 2.0, ageMillis: Long = 0): FreeRunPaceTracker.Warning? {
            val now = second * 1_000
            return tracker.location(config, PaceFix(now - ageMillis, 0.0, 0.0, 2.0, speed), now)
        }
        (1L..5L).forEach { assertNull(fix(it)) }
        assertEquals(PaceBand.TOO_SLOW, fix(6)?.band)
        assertNull(fix(7)) // Existing warning cooldown.
        assertNull(fix(20, ageMillis = 9_000))
        assertNull(tracker.currentWarning)
        tracker.reset() // The recorder paused; old fixes must not establish a warning.
        assertNull(fix(30, speed = 5.0, ageMillis = 2_000))
        (31L..35L).forEach { assertNull(fix(it, speed = 5.0)) }
        assertEquals(PaceBand.TOO_FAST, fix(36, speed = 5.0)?.band)
    }
}
