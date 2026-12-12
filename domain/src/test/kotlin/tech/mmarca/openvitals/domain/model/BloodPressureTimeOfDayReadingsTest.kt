package tech.mmarca.openvitals.domain.model

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.BloodPressureEntry
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows

class BloodPressureTimeOfDayReadingsTest {

    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val windows = BloodPressureTimeWindows.Default

    private fun reading(hour: Int, systolic: Int, diastolic: Int, pulse: Int? = null, day: Int = 1) =
        BloodPressureEntry(
            time = LocalDateTime.of(2026, 6, day, hour, 0).atZone(zone).toInstant(),
            systolicMmHg = systolic,
            diastolicMmHg = diastolic,
            source = "test",
            pulseBpm = pulse,
        )

    private val morning = reading(hour = 7, systolic = 120, diastolic = 80, pulse = 60)
    private val midday = reading(hour = 15, systolic = 150, diastolic = 95)
    private val evening = reading(hour = 21, systolic = 130, diastolic = 84)
    private val afterMidnight = reading(hour = 1, systolic = 140, diastolic = 88, pulse = 70, day = 2)
    private val day = listOf(morning, midday, evening, afterMidnight)

    @Test fun `all day keeps the list as it is`() {
        assertSame(day, day.inTimeOfDay(BloodPressureTimeFilter.ALL_DAY, windows, zone))
    }

    @Test fun `the filters keep the readings of their hours`() {
        assertEquals(
            listOf(morning, evening, afterMidnight),
            day.inTimeOfDay(BloodPressureTimeFilter.MORNING_AND_EVENING, windows, zone),
        )
        assertEquals(listOf(morning), day.inTimeOfDay(BloodPressureTimeFilter.MORNING, windows, zone))
        assertEquals(
            listOf(evening, afterMidnight),
            day.inTimeOfDay(BloodPressureTimeFilter.EVENING, windows, zone),
        )
    }

    @Test fun `averages come for morning, evening, then both`() {
        val averages = bloodPressureWindowAverages(day, windows, zone)

        assertEquals(
            listOf(
                BloodPressureTimeFilter.MORNING,
                BloodPressureTimeFilter.EVENING,
                BloodPressureTimeFilter.MORNING_AND_EVENING,
            ),
            averages.map { it.window },
        )
        val (morningAverage, eveningAverage, both) = averages
        assertEquals(120.0, morningAverage.systolic, 0.001)
        assertEquals(1, morningAverage.readings)
        assertEquals(135.0, eveningAverage.systolic, 0.001)
        assertEquals(86.0, eveningAverage.diastolic, 0.001)
        assertEquals(2, eveningAverage.readings)
        assertEquals(130.0, both.systolic, 0.001)
        assertEquals(3, both.readings)
    }

    @Test fun `the pulse averages only the readings saved with one`() {
        val averages = bloodPressureWindowAverages(day, windows, zone).associateBy { it.window }

        assertEquals(60.0, averages.getValue(BloodPressureTimeFilter.MORNING).pulseBpm!!, 0.001)
        assertEquals(70.0, averages.getValue(BloodPressureTimeFilter.EVENING).pulseBpm!!, 0.001)
        assertEquals(65.0, averages.getValue(BloodPressureTimeFilter.MORNING_AND_EVENING).pulseBpm!!, 0.001)
        assertNull(bloodPressureWindowAverages(listOf(evening), windows, zone).single().pulseBpm)
    }

    @Test fun `a window without readings is left out, and so is the pair`() {
        val averages = bloodPressureWindowAverages(listOf(morning, midday), windows, zone)

        assertEquals(listOf(BloodPressureTimeFilter.MORNING), averages.map { it.window })
        assertTrue(bloodPressureWindowAverages(listOf(midday), windows, zone).isEmpty())
    }
}
