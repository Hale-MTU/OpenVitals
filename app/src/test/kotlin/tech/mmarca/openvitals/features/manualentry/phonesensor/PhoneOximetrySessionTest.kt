package tech.mmarca.openvitals.features.manualentry.phonesensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The events here have the shapes recorded from an Infinix Note 60 Pro's sensor. */
class PhoneOximetrySessionTest {

    private val note60Pro = SupportedPhones.find("Infinix X6878")!!.oximetry

    @Test
    fun `a done event is read as the result, with stress and the unproven HRV skipped`() {
        val reading = note60Pro.layout.parse(floatArrayOf(99f, 105f, 1f, 1f, 4f, 0f, 20f, 70f, 15f))!!

        assertEquals(99, reading.spo2Percent)
        assertEquals(105, reading.heartRateBpm)
        assertNull(reading.hrvMillis)
        assertTrue(reading.fingerOnSensor)
        assertTrue(reading.isResult)
        assertEquals(9, reading.rawValues.size)
    }

    @Test
    fun `a measuring event has a heart rate but is not a result`() {
        val reading = note60Pro.layout.parse(floatArrayOf(0f, 101f, 1f, 1f, 1f, 0f, 0f, 0f, 0f))!!

        assertTrue(reading.hasHeartRate)
        assertFalse(reading.isResult)
        assertNull(reading.hrvMillis)
    }

    @Test
    fun `a short event still counts, with what it lacks read as absent`() {
        val reading = note60Pro.layout.parse(floatArrayOf(98f, 70f))!!

        assertFalse(reading.isDone)
        assertFalse(reading.fingerOnSensor)
        assertNull(note60Pro.layout.parse(floatArrayOf(98f)))
    }

    @Test
    fun `the recorded stream measures from the finger and ends with the sensor's result`() {
        val session = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)

        assertEquals(PhoneOximetryProgress.WaitingForFinger, session.onReading(event(), 1_000))
        // The finger goes on: no heart rate yet, but measuring has begun.
        val fingerOn = session.onReading(event(finger = 1f, algorithm = 1f), 4_000)
        assertTrue(fingerOn is PhoneOximetryProgress.Measuring)
        assertNull((fingerOn as PhoneOximetryProgress.Measuring).heartRateBpm)
        // The heart rate is live, and SpO2 is not there yet.
        val live = session.onReading(event(hr = 101f, finger = 1f, live = 1f, algorithm = 1f), 13_000)
        assertEquals(PhoneOximetryProgress.Measuring(fraction = 0.3f, heartRateBpm = 101, spo2Percent = null), live)
        session.onReading(event(hr = 105f, finger = 1f, live = 1f, algorithm = 1f), 30_000)

        val done = session.onReading(
            event(spo2 = 99f, hr = 105f, finger = 1f, live = 1f, algorithm = 4f, stress = 70f, hrv = 15f),
            33_000,
        )

        assertEquals(PhoneOximetryProgress.Complete(heartRateBpm = 105, spo2Percent = 99, hrvMillis = null), done)
        assertEquals(done, session.onTick(90_000))
    }

    @Test
    fun `a done event left over from an earlier measurement is not a result`() {
        val session = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)
        val old = event(spo2 = 99f, hr = 105f, finger = 1f, live = 1f, algorithm = 4f)

        assertEquals(PhoneOximetryProgress.WaitingForFinger, session.onReading(old, 100))
        assertEquals(PhoneOximetryProgress.WaitingForFinger, session.onReading(old.copy(fingerOnSensor = false), 200))
        // The new measurement starts empty and has its own result.
        val started = session.onReading(event(finger = 1f, algorithm = 1f), 1_000) as PhoneOximetryProgress.Measuring
        assertNull(started.heartRateBpm)
        val done = session.onReading(event(spo2 = 97f, hr = 72f, finger = 1f, live = 1f, algorithm = 4f), 31_000)
        assertEquals(PhoneOximetryProgress.Complete(heartRateBpm = 72, spo2Percent = 97, hrvMillis = null), done)

        // A sensor that never measures anew ends in no reading, not in the old values.
        val stuck = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)
        assertEquals(PhoneOximetryProgress.WaitingForFinger, stuck.onReading(old, 59_000))
        assertEquals(PhoneOximetryProgress.NoReading, stuck.onReading(old, 60_000))
    }

    @Test
    fun `a done event after the finger was lifted is not a result either`() {
        val session = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)
        session.onReading(event(hr = 90f, finger = 1f, live = 1f, algorithm = 1f), 1_000)
        session.onReading(event(), 6_000)

        val late = session.onReading(event(spo2 = 99f, hr = 105f, finger = 1f, live = 1f, algorithm = 4f), 7_000)

        assertEquals(PhoneOximetryProgress.WaitingForFinger, late)
    }

    @Test
    fun `the bar waits short of full until the result`() {
        val session = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)
        session.onReading(event(finger = 1f, algorithm = 1f), 0)
        session.onReading(event(hr = 90f, finger = 1f, live = 1f, algorithm = 1f), 39_000)

        val late = session.onTick(40_000) as PhoneOximetryProgress.Measuring

        assertEquals(0.95f, late.fraction)
    }

    @Test
    fun `no finger within the wait gives up`() {
        val session = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)

        assertEquals(PhoneOximetryProgress.WaitingForFinger, session.onReading(event(), 30_000))
        assertEquals(PhoneOximetryProgress.NoReading, session.onTick(60_000))
    }

    @Test
    fun `no result within the limit gives up even with a finger on`() {
        val session = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)
        session.onReading(event(finger = 1f, algorithm = 1f), 1_000)

        for (at in 5_000L..57_000L step 4_000L) session.onReading(event(hr = 90f, finger = 1f, live = 1f, algorithm = 1f), at)

        assertEquals(PhoneOximetryProgress.NoReading, session.onTick(61_000))
    }

    @Test
    fun `a lifted finger starts the measurement over`() {
        val session = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)
        session.onReading(event(hr = 90f, finger = 1f, live = 1f, algorithm = 1f), 1_000)

        assertEquals(PhoneOximetryProgress.WaitingForFinger, session.onReading(event(), 6_000))
        val back = session.onReading(event(finger = 1f, algorithm = 1f), 7_000) as PhoneOximetryProgress.Measuring
        // The heart rate from before the lift is gone, and the bar starts again.
        assertNull(back.heartRateBpm)
        assertEquals(0f, back.fraction)
    }

    @Test
    fun `entering the reset state drops a started measurement, but not the wait`() {
        val session = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)
        session.onReading(event(live = 2f), 30_000)
        session.onReading(event(live = 1f), 40_000)
        session.onReading(event(live = 2f), 50_000)
        assertEquals(PhoneOximetryProgress.NoReading, session.onTick(60_000))

        val measuring = PhoneOximetrySession(startedAtMillis = 0, timing = note60Pro.timing)
        measuring.onReading(event(hr = 90f, finger = 1f, live = 1f, algorithm = 1f), 1_000)
        assertEquals(PhoneOximetryProgress.WaitingForFinger, measuring.onReading(event(hr = 90f, finger = 1f, live = 2f), 2_000))
    }

    private fun event(
        spo2: Float = 0f,
        hr: Float = 0f,
        finger: Float = 0f,
        live: Float = 0f,
        algorithm: Float = 0f,
        stress: Float = 0f,
        hrv: Float = 0f,
    ): PhoneOximetryReading =
        note60Pro.layout.parse(floatArrayOf(spo2, hr, finger, live, algorithm, 0f, 0f, stress, hrv))!!
}
