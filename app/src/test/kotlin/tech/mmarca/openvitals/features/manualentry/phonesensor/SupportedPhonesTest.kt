package tech.mmarca.openvitals.features.manualentry.phonesensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SupportedPhonesTest {

    @Test
    fun `a phone is found by its model, however it is separated or cased`() {
        for (model in listOf("Infinix X6878", "Infinix-X6878", "INFINIX_X6878")) {
            assertEquals(model, "Infinix Note 60 Pro", SupportedPhones.find(model)?.name)
        }
    }

    @Test
    fun `any other model is not supported`() {
        for (model in listOf(null, "", "-", "Infinix", "Infinix X6879", "Infinix X6878B", "Pixel 9")) {
            assertNull(model, SupportedPhones.find(model))
        }
    }

    @Test
    fun `a layout reads each value where its own phone puts it`() {
        val layout = OximetryEventLayout(
            spo2Index = 3,
            heartRateIndex = 2,
            fingerIndex = 1,
            fingerOnValue = 7,
            liveStateIndex = 4,
            liveStateResetValue = 9,
            algorithmStateIndex = 0,
            algorithmStateDoneValue = 5,
            hrvIndex = 5,
        )
        val values = floatArrayOf(5f, 7f, 64f, 98f, 9f, 38f)

        assertEquals(
            PhoneOximetryReading(
                spo2Percent = 98,
                heartRateBpm = 64,
                fingerOnSensor = true,
                isReset = true,
                isDone = true,
                hrvMillis = 38,
                rawValues = values.toList(),
            ),
            layout.parse(values),
        )
        assertNull(layout.parse(floatArrayOf(5f, 7f, 64f)))
    }
}
