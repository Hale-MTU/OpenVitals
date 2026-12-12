package tech.mmarca.openvitals.domain.preferences

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BloodPressureTimeWindowsTest {

    private fun at(hour: Int, minute: Int = 0) = LocalTime.of(hour, minute)

    @Test fun `a window holds its start but not its end`() {
        val window = DailyTimeWindow(at(4), at(12))

        assertTrue(at(4) in window)
        assertTrue(at(11, 59) in window)
        assertFalse(at(12) in window)
        assertFalse(at(3, 59) in window)
    }

    @Test fun `a window that ends before it starts passes midnight`() {
        val window = DailyTimeWindow(at(19), at(2))

        assertTrue(at(19) in window)
        assertTrue(at(23, 59) in window)
        assertTrue(at(0) in window)
        assertTrue(at(1, 59) in window)
        assertFalse(at(2) in window)
        assertFalse(at(18, 59) in window)
    }

    @Test fun `equal ends make the whole day`() {
        val window = DailyTimeWindow(at(6), at(6))

        assertTrue(at(0) in window)
        assertTrue(at(5, 59) in window)
        assertTrue(at(6) in window)
    }

    @Test fun `the default hours sort a day's readings`() {
        val windows = BloodPressureTimeWindows.Default

        assertEquals(BloodPressureTimeOfDay.MORNING, windows.timeOfDay(at(7)))
        assertEquals(BloodPressureTimeOfDay.EVENING, windows.timeOfDay(at(21)))
        assertEquals(BloodPressureTimeOfDay.EVENING, windows.timeOfDay(at(1)))
        assertNull(windows.timeOfDay(at(15)))
        assertNull(windows.timeOfDay(at(3)))
    }

    @Test fun `morning wins where the windows overlap`() {
        val windows = BloodPressureTimeWindows(
            morning = DailyTimeWindow(at(5), at(12)),
            evening = DailyTimeWindow(at(10), at(23)),
        )

        assertEquals(BloodPressureTimeOfDay.MORNING, windows.timeOfDay(at(11)))
        assertEquals(BloodPressureTimeOfDay.EVENING, windows.timeOfDay(at(12)))
    }

    @Test fun `an instant is read on the clock of the zone given`() {
        val instant = LocalDateTime.of(2026, 6, 1, 11, 0).toInstant(ZoneOffset.UTC)
        val windows = BloodPressureTimeWindows.Default

        assertEquals(BloodPressureTimeOfDay.MORNING, windows.timeOfDay(instant, ZoneOffset.UTC))
        assertEquals(BloodPressureTimeOfDay.EVENING, windows.timeOfDay(instant, ZoneId.of("Asia/Tokyo")))
    }

    @Test fun `each filter keeps its readings`() {
        val morning = BloodPressureTimeOfDay.MORNING
        val evening = BloodPressureTimeOfDay.EVENING
        val expected = mapOf(
            BloodPressureTimeFilter.ALL_DAY to listOf(true, true, true),
            BloodPressureTimeFilter.MORNING_AND_EVENING to listOf(true, true, false),
            BloodPressureTimeFilter.MORNING to listOf(true, false, false),
            BloodPressureTimeFilter.EVENING to listOf(false, true, false),
        )

        expected.forEach { (filter, keeps) ->
            assertEquals(filter.name, keeps, listOf(morning, evening, null).map(filter::keeps))
        }
    }
}
