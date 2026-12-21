package tech.mmarca.openvitals.sensors.ble

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.domain.model.BleSensorCapability

class BleUuidsTest {

    @Test
    fun `the standard sensor services are still in the filter`() {
        assertTrue(
            BleUuids.SCAN_SERVICE_UUIDS.containsAll(
                listOf(
                    BleUuids.HEART_RATE.serviceUuid,
                    BleUuids.CYCLING_SPEED_CADENCE.serviceUuid,
                    BleUuids.CYCLING_POWER.serviceUuid,
                    BleUuids.RUNNING_SPEED_CADENCE.serviceUuid,
                ),
            ),
        )
    }

    @Test
    fun `a paired device offers only the sensor services it has`() {
        val carAudio = UUID.fromString("0000110b-0000-1000-8000-00805f9b34fb")

        assertEquals(emptySet<BleSensorCapability>(), BleUuids.capabilitiesForServices(listOf(carAudio)))
        assertEquals(
            setOf(BleSensorCapability.HEART_RATE),
            BleUuids.capabilitiesForServices(listOf(carAudio, BleUuids.HEART_RATE.serviceUuid)),
        )
    }
}
