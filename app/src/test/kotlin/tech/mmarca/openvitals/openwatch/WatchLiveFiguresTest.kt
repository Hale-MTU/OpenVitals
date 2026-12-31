package tech.mmarca.openvitals.openwatch

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openlink.OpenLinkConnection
import tech.mmarca.openlink.OpenLinkDevice
import tech.mmarca.openlink.OpenLinkDeviceKind
import tech.mmarca.openlink.OpenLinkIntegration
import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openlink.OpenLinkRecordingFeature
import tech.mmarca.openlink.OpenLinkRecordingMode
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkUnits
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.manualentry.activity.recording.watchZoneColor
import tech.mmarca.openvitals.ui.theme.DistanceColor
import tech.mmarca.openvitals.ui.theme.VitalsColor

class WatchLiveFiguresTest {

    private val today = LocalDate.of(2026, 6, 1)

    private fun watch(vararg features: OpenLinkRecordingFeature) = OpenLinkDevice(
        "w", "w", OpenLinkDeviceKind.WATCH, OpenLinkIntegration.WEAROS,
        connection = OpenLinkConnection.CONNECTED, supportsRecording = true,
        recordingFeatures = features.toSet(),
    )

    private val held = WatchWorkoutState("s", "w", 56, 1_000L, OpenLinkRecordingPhase.RECORDING, null, null)

    @Test
    fun `no figure yet is the waiting state, not zeros`() {
        val live = watchLiveState(null, OpenLinkRecordingPhase.RECORDING, watch(), emptyList())
        assertFalse(live.hasFigures)
        assertFalse(live.hasHeartRate)
        assertFalse(watchLiveState(OpenLinkLiveMetrics(), OpenLinkRecordingPhase.RECORDING, watch(), emptyList()).hasFigures)
    }

    @Test
    fun `figures carry over and the units are the watch's own`() {
        val metrics = OpenLinkLiveMetrics(
            elapsedSeconds = 754, heartRateBpm = 143, zone = 3, distanceMeters = 2_500,
            speedDmPerSecond = 28, altitudeMeters = 412, stepIndex = 1, stepRemainingSeconds = 80, lapCount = 2,
        )
        val live = watchLiveState(metrics, OpenLinkRecordingPhase.RECORDING, watch(OpenLinkRecordingFeature.LIVE_METRICS), emptyList())
        assertTrue(live.hasFigures)
        assertEquals(143, live.heartRateBpm)
        assertEquals(3, live.zone)
        assertEquals(754, live.elapsedSeconds)
        assertEquals(2_500, live.distanceMeters)
        assertEquals(2.8, live.speedMetersPerSecond!!, 1e-9)
        assertEquals(412, live.altitudeMeters)
        assertEquals(2, live.stepNumber)
        assertEquals(80, live.stepRemainingSeconds)
        assertTrue(live.reportsLive)
    }

    @Test
    fun `a heart rate without a zone is placed on the bounds the watch was given`() {
        val bounds = listOf(30, 114, 128, 154, 173)
        fun zoneOf(bpm: Int) = watchLiveState(OpenLinkLiveMetrics(heartRateBpm = bpm), OpenLinkRecordingPhase.RECORDING, watch(), bounds).zone
        assertEquals(1, zoneOf(100))
        assertEquals(2, zoneOf(114))
        assertEquals(4, zoneOf(160))
        assertEquals(5, zoneOf(190))
        // The watch's own zone wins over ours.
        assertEquals(2, watchLiveState(OpenLinkLiveMetrics(heartRateBpm = 190, zone = 2), OpenLinkRecordingPhase.RECORDING, watch(), bounds).zone)
        // No zone, no bounds: none is made up.
        assertNull(watchLiveState(OpenLinkLiveMetrics(heartRateBpm = 150), OpenLinkRecordingPhase.RECORDING, watch(), emptyList()).zone)
    }

    @Test
    fun `no heart rate keeps the other figures`() {
        val live = watchLiveState(OpenLinkLiveMetrics(elapsedSeconds = 30), OpenLinkRecordingPhase.RECORDING, watch(), emptyList())
        assertTrue(live.hasFigures)
        assertFalse(live.hasHeartRate)
        assertNull(live.zone)
    }

    @Test
    fun `the lap button needs the lap feature and a running workout`() {
        val metrics = OpenLinkLiveMetrics(elapsedSeconds = 10)
        assertTrue(watchLiveState(metrics, OpenLinkRecordingPhase.RECORDING, watch(OpenLinkRecordingFeature.LAP), emptyList()).canLap)
        assertFalse(watchLiveState(metrics, OpenLinkRecordingPhase.RECORDING, watch(OpenLinkRecordingFeature.LIVE_METRICS), emptyList()).canLap)
        assertFalse(watchLiveState(metrics, OpenLinkRecordingPhase.RECORDING, null, emptyList()).canLap)
        assertFalse(watchLiveState(metrics, OpenLinkRecordingPhase.PAUSED, watch(OpenLinkRecordingFeature.LAP), emptyList()).canLap)
        // Even before the first figure the button is there once the watch offered it.
        assertTrue(watchLiveState(null, OpenLinkRecordingPhase.RECORDING, watch(OpenLinkRecordingFeature.LAP), emptyList()).canLap)
    }

    @Test
    fun `a pause is shown as paused`() {
        assertTrue(watchLiveState(null, OpenLinkRecordingPhase.PAUSED, watch(), emptyList()).paused)
        assertFalse(watchLiveState(null, OpenLinkRecordingPhase.RECORDING, watch(), emptyList()).paused)
    }

    @Test
    fun `zone colours are one per zone and zone 1 is not zone 5`() {
        assertEquals(5, (1..5).map(::watchZoneColor).toSet().size)
        assertEquals(DistanceColor, watchZoneColor(1))
        assertEquals(VitalsColor, watchZoneColor(5))
    }

    @Test
    fun `the start request carries the profile's maximum, its zones and the unit system`() {
        val profile = BodyProfile(birthYear = 1990, maxHeartRateBpm = 190)
        val sent = watchRecordingProfile(profile, UnitSystem.IMPERIAL, today)
        assertEquals(190, sent.maxHeartRateBpm)
        assertEquals(OpenLinkUnits.IMPERIAL, sent.units)
        assertEquals(5, sent.zoneBounds.size)
        assertEquals(30, sent.zoneBounds.first())
        assertEquals(listOf(30, 109, 122, 147, 183), sent.zoneBounds)
        val request = watchRecordingRequest(held, "time:1800", sent)
        assertEquals(OpenLinkRecordingMode.RECORD, request.mode)
        assertEquals("time:1800", request.goal)
        assertEquals(190, request.maxHeartRateBpm)
        assertEquals(sent.zoneBounds, request.zoneBounds)
        assertEquals(OpenLinkUnits.IMPERIAL, request.units)
    }

    @Test
    fun `a resting heart rate makes the zones of the reserve, as the activity screens count them`() {
        val sent = watchRecordingProfile(BodyProfile(maxHeartRateBpm = 190, restingHeartRateBpm = 50), UnitSystem.METRIC, today)
        assertEquals(listOf(50, 92, 106, 134, 176), sent.zoneBounds)
        assertEquals(OpenLinkUnits.METRIC, sent.units)
    }

    @Test
    fun `without a maximum or an age nothing about zones is sent, with an age only the zones`() {
        val none = watchRecordingProfile(BodyProfile(), UnitSystem.METRIC, today)
        assertNull(none.maxHeartRateBpm)
        assertTrue(none.zoneBounds.isEmpty())
        val aged = watchRecordingProfile(BodyProfile(birthYear = 1996), UnitSystem.METRIC, today)
        assertNull(aged.maxHeartRateBpm)
        assertEquals(5, aged.zoneBounds.size)
    }

    @Test
    fun `the notification shows only in the foreground, for a running or paused workout`() {
        val metrics = OpenLinkLiveMetrics(elapsedSeconds = 61, heartRateBpm = 120)
        assertNull(watchNotificationContent(false, OpenLinkRecordingPhase.RECORDING, metrics))
        assertNull(watchNotificationContent(true, null, metrics))
        assertNull(watchNotificationContent(true, OpenLinkRecordingPhase.STOPPED, metrics))
        assertNull(watchNotificationContent(true, OpenLinkRecordingPhase.STARTING, metrics))
        assertEquals(
            WatchNotificationContent(61, 120, paused = false),
            watchNotificationContent(true, OpenLinkRecordingPhase.RECORDING, metrics),
        )
        assertEquals(
            WatchNotificationContent(null, null, paused = true),
            watchNotificationContent(true, OpenLinkRecordingPhase.PAUSED, null),
        )
    }
}
