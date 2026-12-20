package tech.mmarca.openvitals.openwatch

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingState
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingStatus
import tech.mmarca.openvitals.features.manualentry.activity.recording.movingDuration

/** What OpenWatch is told of a recording, for a band that shows the phone's workout. */
class OpenWatchRecordingProgressTest {

    private val start = Instant.parse("2026-12-20T10:14:06Z")

    @Test
    fun `a recording's moving time, distance, speeds, climb and energy, the pause left out`() {
        val state = ActivityRecordingState(
            status = ActivityRecordingStatus.RECORDING,
            startTime = start,
            totalPausedMillis = 8_000,
            distanceMeters = 136.0,
            currentSpeedMetersPerSecond = 1.0,
            maxSpeedMetersPerSecond = 4.0,
            elevationGainedMeters = 4.0,
            elevationLostMeters = 3.0,
            goalKcal = 11.0,
        )

        val progress = recordingProgress("openvitals-1", state, start.plusSeconds(256))

        assertEquals(OpenLinkRecordingPhase.RECORDING, progress.phase)
        assertEquals(248L, progress.elapsedSeconds)
        assertEquals(136.0, progress.distanceMetres)
        assertEquals(136.0 / 248, progress.averageSpeedMetresPerSecond!!, 1e-9)
        assertEquals(4.0, progress.maxSpeedMetresPerSecond)
        assertEquals(4.0, progress.ascentMetres)
        assertEquals(3.0, progress.descentMetres)
        assertEquals(11.0, progress.activeKcal)
    }

    @Test
    fun `a paused recording says so, the barometer's climb is taken where the phone has one, and no energy without a calorie goal`() {
        val state = ActivityRecordingState(
            status = ActivityRecordingStatus.PAUSED,
            startTime = start,
            pausedStartedAt = start.plusSeconds(60),
            elevationGainedMeters = 9.0,
            hasBarometerElevation = true,
            barometerElevationGainedMeters = 2.0,
        )

        val progress = recordingProgress("openvitals-1", state, start.plusSeconds(90))

        assertEquals(OpenLinkRecordingPhase.PAUSED, progress.phase)
        // The band shows the moving time the recording screen shows.
        assertEquals(state.movingDuration(start.plusSeconds(90)).seconds, progress.elapsedSeconds)
        assertEquals(2.0, progress.ascentMetres)
        assertNull(progress.distanceMetres)
        assertNull(progress.activeKcal)
    }
}
