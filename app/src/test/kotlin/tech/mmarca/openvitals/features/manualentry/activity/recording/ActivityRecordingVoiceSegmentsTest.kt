package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.healthcalculations.model.ActivityRecordingLap
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer

class ActivityRecordingVoiceSegmentsTest {
    private val start = Instant.parse("2026-01-01T10:00:00Z")
    private fun at(seconds: Long) = start.plusSeconds(seconds)
    private fun point(seconds: Long, longitude: Double) = ExerciseRoutePoint(at(seconds), 0.0, longitude, null, 2.0, null)
    private val state = ActivityRecordingState(status = ActivityRecordingStatus.RECORDING, startTime = start)

    @Test fun `manual lap boundaries exclude workout history and clip overlapping pauses`() {
        val current = state.copy(
            gpsStatus = ActivityGpsStatus.FIX,
            manualLaps = listOf(ActivityRecordingLap(start, at(10), 123.0), ActivityRecordingLap(at(10), at(60), null)),
            pauseIntervals = listOf(ActivityPauseInterval(at(9), at(15)), ActivityPauseInterval(at(30), at(45))),
            points = listOf(point(0, .0), point(9, .0001), point(15, .001), point(30, .0012), point(45, .002), point(60, .0022)),
            routeBreakIndexes = listOf(2, 4),
        )
        val samples = BleRecordingSampleBuffer().withHeartRateSample(at(3), 250)
            .withHeartRateSample(at(10), 210).withHeartRateSample(at(15), 100).withHeartRateSample(at(45), 140)
            .withHeartRateSample(at(60), 190).withPowerSample(at(41), 500.0).withPowerSample(at(45), 0.0)
            .withPowerSample(at(55), 200.0).withPowerSample(at(60), 600.0)
        val closed = requireNotNull(current.voiceManualLap(at(70), completed = true))
        assertEquals(RecordingVoiceSegment(at(10), at(60)), closed)
        assertEquals(30_000L, closed.activeMillis(current))
        assertEquals(120L, closed.averageHeartRate(current, samples))
        assertEquals(100.0, requireNotNull(closed.averagePower(current, samples)), 0.0)
        assertTrue(requireNotNull(current.voiceLapDistance(closed)) in 44.0..45.0)
        assertNull(current.copy(pauseIntervals = emptyList()).voiceLapDistance(closed))
        assertNull(current.copy(gpsStatus = ActivityGpsStatus.LOST).voiceLapDistance(closed))

        val open = requireNotNull(current.voiceManualLap(at(70), completed = false))
        assertEquals(RecordingVoiceSegment(at(60), at(70)), open)
        assertEquals(190L, open.averageHeartRate(current, samples))
        assertNull(current.voiceLapDistance(open))
        assertNull(state.voiceManualLap(at(70), completed = true))
        assertEquals(RecordingVoiceSegment(start, at(70)), state.voiceManualLap(at(70), completed = false))
    }

    @Test fun `latest distance split interpolates its own boundaries and does not use remainder metrics`() {
        val route = state.copy(
            points = listOf(point(0, .0), point(60, .006), point(120, .012)), distanceMeters = 1_200.0,
        )
        val split = requireNotNull(route.voiceDistanceSplit(500, at(120), ::syntheticEdgeMeters))
        assertEquals(RecordingVoiceSegment(at(50), at(100)), split)
        assertEquals(50_000L, split.activeMillis(route))
        val samples = BleRecordingSampleBuffer().withHeartRateSample(at(49), 200).withHeartRateSample(at(50), 110)
            .withHeartRateSample(at(99), 130).withHeartRateSample(at(100), 200)
        assertEquals(120L, split.averageHeartRate(route, samples))
        assertNull(split.averagePower(route, samples))
        assertNull(route.copy(sensorDistanceMeters = 1_200.0).voiceDistanceSplit(500, at(120), ::syntheticEdgeMeters))
        assertNull(route.copy(distanceMeters = 499.0).voiceDistanceSplit(500, at(120), ::syntheticEdgeMeters))
        assertNull(route.copy(pauseIntervals = listOf(ActivityPauseInterval(at(60), at(70))))
            .voiceDistanceSplit(500, at(120), ::syntheticEdgeMeters))
    }

    @Test fun `use the first crossing of a split boundary even if stopped at that distance`() {
        val route = state.copy(
            points = listOf(point(0, 0.0), point(50, .005), point(60, .005), point(110, .010), point(120, .010), point(130, .011)),
            distanceMeters = 1_100.0,
        )
        assertEquals(RecordingVoiceSegment(at(50), at(110)), route.voiceDistanceSplit(500, at(130), ::syntheticEdgeMeters))
    }

    @Test fun `skip a split crossing a route break but speak later measured splits`() {
        val route = state.copy(
            points = listOf(point(0, .0), point(40, .004), point(90, .010), point(145, .0155)),
            routeBreakIndexes = listOf(2), distanceMeters = 950.0,
        )
        assertNull(route.voiceDistanceSplit(500, at(145), ::syntheticEdgeMeters))
        val resumed = route.copy(points = route.points + point(160, .017), distanceMeters = 1_100.0)
        assertEquals(RecordingVoiceSegment(at(100), at(150)), resumed.voiceDistanceSplit(500, at(160), ::syntheticEdgeMeters))
    }

    private fun syntheticEdgeMeters(before: ExerciseRoutePoint, after: ExerciseRoutePoint): Double =
        (after.longitude - before.longitude) * 100_000.0
}
