package tech.mmarca.openvitals.data.repository

import android.content.Context
import androidx.core.content.edit
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.openvitals.util.MainDispatcherRule

class LegacyDeviceDataCleanerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val sensorList = FakeSharedPreferences()
    private val context: Context = mockk {
        every { getSharedPreferences(LegacyDeviceDataCleaner.SENSOR_LIST, any()) } returns sensorList
        every { deleteSharedPreferences(any()) } returns true
    }
    private val cleaner = LegacyDeviceDataCleaner(context, mainDispatcherRule.dispatcherProvider)

    @Test
    fun `deletes every preference file the removed device code used, the sensor list with them`() = runTest {
        cleaner.clean()

        LegacyDeviceDataCleaner.LegacyPrefsFiles.forEach { file ->
            verify(exactly = 1) { context.deleteSharedPreferences(file) }
        }
        verify(exactly = 1) { context.deleteSharedPreferences("ble_sensor_devices") }
        verify(exactly = 0) { context.deleteSharedPreferences("openvitals_prefs") }
    }

    @Test
    fun `a sensor list holds a sensor when an entry streamed a reading, not for a watch that only synced`() = runTest {
        assertFalse(cleaner.hadSensors())

        sensorList.edit { putString("devices", """[{"id":"w","kind":"WATCH","capabilities":[]}]""") }
        assertFalse(cleaner.hadSensors())

        sensorList.edit { putString("devices", """[{"id":"w","kind":"WATCH","capabilities":[]},{"id":"s","capabilities":["HEART_RATE"]}]""") }
        assertTrue(cleaner.hadSensors())

        sensorList.edit { putString("devices", "not json") }
        assertFalse(cleaner.hadSensors())
    }
}
