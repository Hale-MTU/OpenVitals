package tech.mmarca.openvitals.features.manualentry.phonesensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow

/** The phone's own heart rate and SpO2 sensor, as a stream of readings while collected. */
interface PhoneVitalsSensor {
    /** False on a phone that is not in [SupportedPhones], or lacks its sensor. */
    val isAvailable: Boolean

    /** The phone's pace, or null when it is not supported. */
    val timing: OximetryTiming?

    /** Registering lights the sensor; cancelling the collection turns it off again. */
    fun readings(): Flow<PhoneOximetryReading>
}

/**
 * The maker's sensor of a phone in [SupportedPhones], found as the first sensor of its
 * string type among all, and read at the normal rate. It needs no runtime permission.
 */
class AndroidPhoneOximetrySensor(context: Context) : PhoneVitalsSensor {
    private val profile: OximetryProfile? = SupportedPhones.find(Build.MODEL)?.oximetry
    private val sensorManager: SensorManager? = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? by lazy {
        profile?.let { wanted ->
            sensorManager?.getSensorList(Sensor.TYPE_ALL)?.firstOrNull { it.stringType == wanted.sensorStringType }
        }
    }

    override val isAvailable: Boolean
        get() = sensor != null

    override val timing: OximetryTiming?
        get() = profile?.timing

    override fun readings(): Flow<PhoneOximetryReading> {
        val manager = sensorManager ?: return emptyFlow()
        val oximetry = sensor ?: return emptyFlow()
        val layout = profile?.layout ?: return emptyFlow()
        return callbackFlow {
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    // The event's array is reused by the framework, so it is parsed here and now.
                    layout.parse(event.values)?.let { trySend(it) }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            if (!manager.registerListener(listener, oximetry, SensorManager.SENSOR_DELAY_NORMAL)) {
                close()
                return@callbackFlow
            }
            awaitClose { manager.unregisterListener(listener) }
        }
    }

    companion object {
        /** Whether this phone is supported and has its sensor, for showing the entry point. */
        fun isPresent(context: Context): Boolean = AndroidPhoneOximetrySensor(context).isAvailable
    }
}
