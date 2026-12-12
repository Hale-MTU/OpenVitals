package tech.mmarca.openvitals.data.repository

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows
import tech.mmarca.openvitals.domain.preferences.DailyTimeWindow
import tech.mmarca.openvitals.util.FakeSharedPreferences

class BloodPressureTimeOfDayStoreTest {

    private val prefs = FakeSharedPreferences()

    @Test
    fun `nothing stored reads as the default hours and all day`() {
        val store = BloodPressureTimeOfDayStore(prefs)

        assertEquals(BloodPressureTimeWindows.Default, store.bloodPressureTimeWindows)
        assertEquals(BloodPressureTimeFilter.ALL_DAY, store.bloodPressureTimeFilter)
    }

    @Test
    fun `chosen hours and filter survive a restart and reach the flows`() {
        val store = BloodPressureTimeOfDayStore(prefs)
        val windows = BloodPressureTimeWindows(
            morning = DailyTimeWindow(LocalTime.of(6, 30), LocalTime.of(9, 0)),
            evening = DailyTimeWindow(LocalTime.of(22, 0), LocalTime.of(0, 30)),
        )

        store.bloodPressureTimeWindows = windows
        store.bloodPressureTimeFilter = BloodPressureTimeFilter.EVENING

        assertEquals(windows, store.bloodPressureTimeWindowsFlow.value)
        assertEquals(BloodPressureTimeFilter.EVENING, store.bloodPressureTimeFilterFlow.value)
        val reopened = BloodPressureTimeOfDayStore(prefs)
        assertEquals(windows, reopened.bloodPressureTimeWindows)
        assertEquals(BloodPressureTimeFilter.EVENING, reopened.bloodPressureTimeFilter)
    }

    @Test
    fun `a stored value that does not parse reads as its own default`() {
        prefs.edit()
            .putString("bp_morning_start", "05:00")
            .putString("bp_morning_end", "noon")
            .putString("bp_time_filter", "AFTERNOON")
            .apply()

        val store = BloodPressureTimeOfDayStore(prefs)

        assertEquals(
            DailyTimeWindow(LocalTime.of(5, 0), BloodPressureTimeWindows.DefaultMorning.end),
            store.bloodPressureTimeWindows.morning,
        )
        assertEquals(BloodPressureTimeWindows.DefaultEvening, store.bloodPressureTimeWindows.evening)
        assertEquals(BloodPressureTimeFilter.ALL_DAY, store.bloodPressureTimeFilter)
    }
}
