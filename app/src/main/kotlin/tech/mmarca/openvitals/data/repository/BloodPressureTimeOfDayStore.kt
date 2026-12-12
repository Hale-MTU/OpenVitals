package tech.mmarca.openvitals.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalTime
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tech.mmarca.openvitals.data.repository.contract.BloodPressureTimeOfDayPreferences
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows
import tech.mmarca.openvitals.domain.preferences.DailyTimeWindow

/**
 * Blood pressure's morning and evening hours, in the app's preferences file so a backup carries
 * them. A time that does not parse reads as its default.
 */
@Singleton
class BloodPressureTimeOfDayStore internal constructor(
    private val prefs: SharedPreferences,
) : BloodPressureTimeOfDayPreferences {

    @Inject
    constructor(@ApplicationContext context: Context) :
        this(context.getSharedPreferences(PreferencesRepository.PREFS_FILE, Context.MODE_PRIVATE))

    private val windows = MutableStateFlow(readWindows())
    private val filter = MutableStateFlow(readFilter())

    override val bloodPressureTimeWindowsFlow: StateFlow<BloodPressureTimeWindows> = windows.asStateFlow()

    override val bloodPressureTimeFilterFlow: StateFlow<BloodPressureTimeFilter> = filter.asStateFlow()

    override var bloodPressureTimeWindows: BloodPressureTimeWindows
        get() = windows.value
        @Synchronized set(value) {
            prefs.edit {
                putString(KEY_MORNING_START, value.morning.start.toString())
                putString(KEY_MORNING_END, value.morning.end.toString())
                putString(KEY_EVENING_START, value.evening.start.toString())
                putString(KEY_EVENING_END, value.evening.end.toString())
            }
            windows.value = value
        }

    override var bloodPressureTimeFilter: BloodPressureTimeFilter
        get() = filter.value
        @Synchronized set(value) {
            prefs.edit { putString(KEY_FILTER, value.name) }
            filter.value = value
        }

    private fun readWindows(): BloodPressureTimeWindows {
        val morning = BloodPressureTimeWindows.DefaultMorning
        val evening = BloodPressureTimeWindows.DefaultEvening
        return BloodPressureTimeWindows(
            morning = DailyTimeWindow(time(KEY_MORNING_START, morning.start), time(KEY_MORNING_END, morning.end)),
            evening = DailyTimeWindow(time(KEY_EVENING_START, evening.start), time(KEY_EVENING_END, evening.end)),
        )
    }

    private fun time(key: String, default: LocalTime): LocalTime {
        val stored = prefs.getString(key, null) ?: return default
        return try {
            LocalTime.parse(stored)
        } catch (_: DateTimeParseException) {
            default
        }
    }

    private fun readFilter(): BloodPressureTimeFilter =
        prefs.getString(KEY_FILTER, null)
            ?.let { name -> BloodPressureTimeFilter.entries.firstOrNull { it.name == name } }
            ?: BloodPressureTimeFilter.ALL_DAY

    private companion object {
        const val KEY_MORNING_START = "bp_morning_start"
        const val KEY_MORNING_END = "bp_morning_end"
        const val KEY_EVENING_START = "bp_evening_start"
        const val KEY_EVENING_END = "bp_evening_end"
        const val KEY_FILTER = "bp_time_filter"
    }
}
