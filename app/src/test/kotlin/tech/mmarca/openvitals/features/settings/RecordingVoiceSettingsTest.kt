package tech.mmarca.openvitals.features.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openvitals.domain.preferences.RecordingPaceBounds
import tech.mmarca.openvitals.domain.preferences.UnitSystem

class RecordingVoiceSettingsTest {
    @Test fun `pace settings accept ordered minutes and seconds without guessing invalid input`() {
        assertEquals(330, parsePaceSeconds("5:30"))
        assertNull(parsePaceSeconds("5:60"))
        assertNull(parsePaceSeconds("5.30"))
        assertNull(parsePaceSeconds("5:+2"))
        assertNull(RecordingPaceBounds.create(390, 330, UnitSystem.METRIC))
        assertNull(RecordingPaceBounds.create(119, 300, UnitSystem.METRIC))
        assertEquals(UnitSystem.IMPERIAL, RecordingPaceBounds.create(330, 390, UnitSystem.IMPERIAL)?.unit)
    }
}
