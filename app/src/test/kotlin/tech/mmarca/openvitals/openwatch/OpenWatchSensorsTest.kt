package tech.mmarca.openvitals.openwatch

import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openlink.OpenLinkSampleType
import tech.mmarca.openvitals.domain.model.BleConnectionStatus
import tech.mmarca.openvitals.domain.model.BleSensorCapability
import tech.mmarca.openvitals.domain.model.sensorCapabilitiesForExercise

/**
 * The readings OpenWatch's devices stream into a recording: shown while fresh, kept as samples
 * while it records, one source per figure, the wheel's steps added up.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenWatchSensorsTest {

    private var now = Instant.parse("2026-12-21T09:00:00Z")

    private fun TestScope.sensors() = OpenWatchSensors({ now }, backgroundScope)

    private fun OpenWatchSensors.reading(source: String, type: OpenLinkSampleType, value: Double, secondsAgo: Long = 0) =
        accept("openwatch:$source", source, type, value, now.minusSeconds(secondsAgo))

    @Test
    fun `a ride's figures are shown and recorded, each kind in its own series`() = runTest {
        val sensors = sensors()
        sensors.startRecording()

        sensors.reading("hub", OpenLinkSampleType.POWER, 245.0)
        sensors.reading("hub", OpenLinkSampleType.CYCLING_CADENCE, 88.6)
        sensors.reading("hub", OpenLinkSampleType.CYCLING_SPEED, 9.5)
        sensors.reading("hub", OpenLinkSampleType.CYCLING_DISTANCE, 9.4)
        sensors.reading("hub", OpenLinkSampleType.CYCLING_DISTANCE, 9.6)

        val metrics = sensors.metrics.value
        assertEquals(245.0, metrics.powerWatts)
        assertEquals(88L, metrics.cyclingCadenceRpm)
        assertEquals(9.5, metrics.cyclingSpeedMetersPerSecond)
        assertEquals(19.0, metrics.cyclingDistanceMeters!!, 0.001)
        assertEquals(
            setOf(BleSensorCapability.CYCLING_POWER, BleSensorCapability.CYCLING_CADENCE, BleSensorCapability.CYCLING_SPEED_DISTANCE),
            metrics.deviceStatuses.single().capabilities,
        )

        val samples = sensors.stopRecording()
        assertEquals(listOf(245.0), samples.powerSamples.map { it.watts })
        assertEquals(listOf(88L), samples.cyclingCadenceSamples.map { it.rpm })
        assertEquals(listOf(false), samples.speedSamples.map { it.isRunning })
        assertNull("the sources go with the recording", sensors.metrics.value.cyclingDistanceMeters)
    }

    @Test
    fun `a foot pod's speed and cadence are a run's`() = runTest {
        val sensors = sensors()
        sensors.startRecording()

        sensors.reading("pod", OpenLinkSampleType.RUNNING_SPEED, 3.2)
        sensors.reading("pod", OpenLinkSampleType.CADENCE, 172.0)

        assertEquals(3.2, sensors.metrics.value.runningSpeedMetersPerSecond)
        assertEquals(172L, sensors.metrics.value.runningCadenceRpm)
        val samples = sensors.stopRecording()
        assertEquals(listOf(true), samples.speedSamples.map { it.isRunning })
        assertEquals(listOf(172L), samples.stepsCadenceSamples.map { it.stepsPerMinute })
    }

    @Test
    fun `of two sources of one figure, the first keeps it while it stays fresh`() = runTest {
        val sensors = sensors()
        sensors.startRecording()

        sensors.reading("meter", OpenLinkSampleType.POWER, 250.0)
        sensors.reading("trainer", OpenLinkSampleType.POWER, 230.0)
        assertEquals(250.0, sensors.metrics.value.powerWatts)

        now = now.plusSeconds(11)
        sensors.reading("trainer", OpenLinkSampleType.POWER, 232.0)
        assertEquals(232.0, sensors.metrics.value.powerWatts)
        assertEquals(listOf(250.0, 232.0), sensors.stopRecording().powerSamples.map { it.watts })
    }

    @Test
    fun `a strap's heart rate is stored already, and a preview records nothing`() = runTest {
        val sensors = sensors()
        sensors.startPreview(exerciseType = 56)
        sensors.accept("openwatch:strap", "HRM-Pro", OpenLinkSampleType.HEART_RATE, 141.0, now, stored = true, strap = true)
        assertEquals(141L, sensors.metrics.value.heartRateBpm)
        assertEquals(56, sensors.preview.value)

        sensors.startRecording()
        assertNull("a recording ends the preview", sensors.preview.value)
        sensors.accept("openwatch:strap", "HRM-Pro", OpenLinkSampleType.HEART_RATE, 143.0, now, stored = true, strap = true)

        val samples = sensors.stopRecording()
        assertEquals(listOf(143L), samples.heartRateSamples.map { it.beatsPerMinute })
        assertTrue(samples.heartRateSamplesToWrite().isEmpty())
    }

    @Test
    fun `a figure no source renews leaves the metrics, and its source shows as reconnecting`() = runTest {
        val sensors = sensors()
        sensors.reading("hub", OpenLinkSampleType.POWER, 200.0)

        now = now.plusSeconds(11)
        advanceTimeBy(1_100)

        assertNull(sensors.metrics.value.powerWatts)
        assertEquals(BleConnectionStatus.RECONNECTING, sensors.metrics.value.deviceStatuses.single().status)
        sensors.clearSources()
        assertTrue(sensors.metrics.value.deviceStatuses.isEmpty())
    }

    @Test
    fun `a workout asks OpenWatch for what it reads`() {
        assertEquals(setOf(OpenLinkSampleType.HEART_RATE), liveSampleTypes(sensorCapabilitiesForExercise(EXERCISE_OTHER)))
        assertEquals(
            setOf(
                OpenLinkSampleType.HEART_RATE,
                OpenLinkSampleType.POWER,
                OpenLinkSampleType.CYCLING_CADENCE,
                OpenLinkSampleType.CYCLING_SPEED,
                OpenLinkSampleType.CYCLING_DISTANCE,
            ),
            liveSampleTypes(sensorCapabilitiesForExercise(EXERCISE_BIKING)),
        )
        assertEquals(
            setOf(OpenLinkSampleType.HEART_RATE, OpenLinkSampleType.RUNNING_SPEED, OpenLinkSampleType.CADENCE),
            liveSampleTypes(sensorCapabilitiesForExercise(EXERCISE_RUNNING)),
        )
    }

    private companion object {
        const val EXERCISE_OTHER = 0
        const val EXERCISE_BIKING = 8
        const val EXERCISE_RUNNING = 56
    }
}
