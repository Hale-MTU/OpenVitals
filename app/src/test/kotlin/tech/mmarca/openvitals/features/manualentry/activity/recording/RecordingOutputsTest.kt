package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordingOutputsTest {
    private val speaker = RecordingOutput(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "speaker")
    private val headphones = RecordingOutput(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, "headphones")
    private val wireless = RecordingOutput(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "wireless")

    @Test fun `unrelated device changes do not silence unchanged known output`() {
        val before = RecordingOutputs(setOf(speaker, headphones, wireless), setOf(headphones))
        val after = RecordingOutputs(setOf(speaker, headphones), setOf(headphones))
        assertNull(before.changeTo(after, removed = setOf(wireless)))
        assertNull(after.changeTo(before, removed = emptySet()))
    }

    @Test fun `known route loss and private disconnect when route is unknown require resume`() {
        val before = RecordingOutputs(setOf(speaker, headphones), setOf(headphones))
        val after = RecordingOutputs(setOf(speaker), setOf(speaker))
        assertEquals(RecordingOutputChange.LOST, before.changeTo(after, removed = emptySet()))
        assertEquals(RecordingOutputChange.LOST, before.changeTo(before, removed = setOf(headphones)))
        assertEquals(RecordingOutputChange.LOST, before.copy(routed = null).changeTo(after.copy(routed = null), emptySet()))
        assertEquals(RecordingOutputChange.CHANGED, after.changeTo(before, emptySet()))
    }
}
