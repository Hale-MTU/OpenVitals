package tech.mmarca.openvitals.openwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import tech.mmarca.openlink.OpenLinkConnection
import tech.mmarca.openlink.OpenLinkDevice
import tech.mmarca.openlink.OpenLinkDeviceKind
import tech.mmarca.openlink.OpenLinkIntegration
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingState
import tech.mmarca.openlink.OpenLinkWorkoutSummary
import tech.mmarca.openvitals.features.manualentry.activity.recording.watchWorkoutPhaseText

class OpenWatchRecordedWorkoutTest {

    private val running = 56

    private fun watch(
        id: String = "w",
        connection: OpenLinkConnection = OpenLinkConnection.CONNECTED,
        recording: Boolean = true,
        types: Set<Int> = setOf(running),
    ) = OpenLinkDevice(
        id, id, OpenLinkDeviceKind.WATCH, OpenLinkIntegration.WEAROS,
        connection = connection, supportsRecording = recording, exerciseTypes = types,
    )

    private val held = WatchWorkoutState("s", "w", running, 1_000L, OpenLinkRecordingPhase.STARTING, null, null)

    private fun report(phase: OpenLinkRecordingPhase, reason: String? = null, summary: OpenLinkWorkoutSummary? = null, session: String = "s") =
        OpenLinkRecordingState(session, "w", phase, reason, 2_000L, summary)

    @Test
    fun `the offer needs a connected watch that records and lists the type`() {
        assertEquals("w", recordingDeviceFor(listOf(watch()), running)?.id)
        assertNull(recordingDeviceFor(listOf(watch(connection = OpenLinkConnection.DISCONNECTED)), running))
        assertNull(recordingDeviceFor(listOf(watch(recording = false)), running))
        assertNull(recordingDeviceFor(listOf(watch(types = setOf(8))), running))
        assertNull(recordingDeviceFor(emptyList(), running))
    }

    @Test
    fun `a report moves the workout, another session's does not`() {
        assertEquals(OpenLinkRecordingPhase.PAUSED, held.after(report(OpenLinkRecordingPhase.PAUSED)).phase)
        assertSame(held, held.after(report(OpenLinkRecordingPhase.STOPPED, session = "other")))
    }

    @Test
    fun `a running workout lacks GPS while the watch says so, and not once it has a position`() {
        val without = held.after(report(OpenLinkRecordingPhase.RECORDING, reason = OpenLinkRecordingState.REASON_NO_GPS))
        assertEquals(true, without.lacksGps)
        assertEquals(false, without.after(report(OpenLinkRecordingPhase.RECORDING)).lacksGps)
        assertEquals(false, held.copy(phase = OpenLinkRecordingPhase.FAILED, reason = OpenLinkRecordingState.REASON_NO_GPS).lacksGps)
    }

    @Test
    fun `a fuller end replaces the summary, a later report without one keeps it`() {
        val first = OpenLinkWorkoutSummary(zoneSeconds = listOf(60, 120))
        val fuller = first.copy(heartRateRecovery1MinBpm = 22)
        val stopped = held.after(report(OpenLinkRecordingPhase.STOPPED, summary = first))
        assertEquals(first, stopped.summary)
        assertEquals(fuller, stopped.after(report(OpenLinkRecordingPhase.STOPPED, summary = fuller)).summary)
        assertEquals(first, stopped.after(report(OpenLinkRecordingPhase.STOPPED)).summary)
    }

    @Test
    fun `an end on the watch and each refusal have a line of their own`() {
        val lines = listOf(
            OpenLinkRecordingState.REASON_BUSY,
            OpenLinkRecordingState.REASON_NOT_CONNECTED,
            OpenLinkRecordingState.REASON_NO_DEVICE,
            OpenLinkRecordingState.REASON_UNSUPPORTED,
            OpenLinkRecordingState.REASON_NO_GPS,
            null,
        ).map { watchWorkoutPhaseText(held.copy(phase = OpenLinkRecordingPhase.FAILED, reason = it)) }
        assertEquals(lines.size - 1, lines.dropLast(1).toSet().size)
        assertEquals(
            false,
            watchWorkoutPhaseText(held.copy(phase = OpenLinkRecordingPhase.STOPPED, reason = OpenLinkRecordingState.REASON_STOPPED_ON_DEVICE)) ==
                watchWorkoutPhaseText(held.copy(phase = OpenLinkRecordingPhase.STOPPED)),
        )
    }
}
