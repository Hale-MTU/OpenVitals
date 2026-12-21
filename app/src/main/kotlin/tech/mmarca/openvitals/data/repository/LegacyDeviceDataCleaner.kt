package tech.mmarca.openvitals.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext
import org.json.JSONArray
import tech.mmarca.openvitals.core.performance.DispatcherProvider

/**
 * Removes what the device code left on disk when it moved to OpenWatch: the preference files of
 * the Garmin, Wear OS and scale stores, and the sensor list that Settings → Sensors kept before
 * the sensors moved too. Health Connect is not touched; the records the devices wrote stay.
 * Idempotent: a missing file is a no-op.
 */
@Singleton
class LegacyDeviceDataCleaner @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dispatchers: DispatcherProvider,
) {

    /** Whether the sensor list kept before the sensors moved holds a sensor, one with a reading it streamed. */
    suspend fun hadSensors(): Boolean = withContext(dispatchers.io) {
        val stored = context.getSharedPreferences(SENSOR_LIST, Context.MODE_PRIVATE).getString(SENSOR_LIST_KEY, null)
            ?: return@withContext false
        runCatching {
            val devices = JSONArray(stored)
            (0 until devices.length()).any { i -> (devices.optJSONObject(i)?.optJSONArray("capabilities")?.length() ?: 0) > 0 }
        }.getOrDefault(false)
    }

    suspend fun clean() = withContext(dispatchers.io) {
        LegacyPrefsFiles.forEach { file -> context.deleteSharedPreferences(file) }
    }

    companion object {
        /** The sensor list Settings → Sensors kept, and the key it kept the list under. */
        const val SENSOR_LIST = "ble_sensor_devices"
        private const val SENSOR_LIST_KEY = "devices"

        /** The preference files of the removed stores, by the names they used. */
        val LegacyPrefsFiles: List<String> = listOf(
            SENSOR_LIST, // BleDeviceRepository: the sensors, and the watches before them
            "xiaomi_scale", // XiaomiScaleStore: the scale's address and bind key
            "wearos_link", // WearOsLinkStore: the watch trust tokens
            "wearos_sync_cursors", // WearOsSyncCursorStore
            "garmin_device_state", // GarminDeviceStateStore
            "garmin_agps", // GarminAgpsStore
            "garmin_counter_watermarks", // GarminCounterWatermarkStore
            "garmin_watch_notifications", // WatchNotificationPrefsStore
            "openvitals_notification_listener", // NotificationStore
            "weather_store", // WeatherStore
        )
    }
}
