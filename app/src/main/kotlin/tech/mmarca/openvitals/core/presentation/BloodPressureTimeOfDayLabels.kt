package tech.mmarca.openvitals.core.presentation

import androidx.annotation.StringRes
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeOfDay

/** The labels of blood pressure's morning and evening, for Settings, the screen and the report. */

@StringRes
fun BloodPressureTimeOfDay.labelRes(): Int = when (this) {
    BloodPressureTimeOfDay.MORNING -> R.string.bp_time_filter_morning
    BloodPressureTimeOfDay.EVENING -> R.string.bp_time_filter_evening
}

@StringRes
fun BloodPressureTimeFilter.labelRes(): Int = when (this) {
    BloodPressureTimeFilter.ALL_DAY -> R.string.bp_time_filter_all_day
    BloodPressureTimeFilter.MORNING_AND_EVENING -> R.string.bp_time_filter_morning_evening
    BloodPressureTimeFilter.MORNING -> R.string.bp_time_filter_morning
    BloodPressureTimeFilter.EVENING -> R.string.bp_time_filter_evening
}
