package tech.mmarca.openvitals.domain.model

import java.time.ZoneId
import tech.mmarca.healthcalculations.model.BloodPressureEntry
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeOfDay
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows

/** The readings [filter] keeps, read on the clock of [zone]. */
fun List<BloodPressureEntry>.inTimeOfDay(
    filter: BloodPressureTimeFilter,
    windows: BloodPressureTimeWindows,
    zone: ZoneId,
): List<BloodPressureEntry> =
    if (filter == BloodPressureTimeFilter.ALL_DAY) this
    else filter { filter.keeps(windows.timeOfDay(it.time, zone)) }

/**
 * The average of the readings in [window]: MORNING, EVENING or MORNING_AND_EVENING.
 * [pulseBpm] averages the readings saved with a pulse; null when none was.
 */
data class BloodPressureWindowAverage(
    val window: BloodPressureTimeFilter,
    val systolic: Double,
    val diastolic: Double,
    val readings: Int,
    val pulseBpm: Double?,
)

/**
 * Morning, evening, then the two together. A window with no reading is left out, and the
 * combined row needs both.
 */
fun bloodPressureWindowAverages(
    entries: List<BloodPressureEntry>,
    windows: BloodPressureTimeWindows,
    zone: ZoneId,
): List<BloodPressureWindowAverage> {
    val byTimeOfDay = entries.groupBy { windows.timeOfDay(it.time, zone) }
    val morning = byTimeOfDay[BloodPressureTimeOfDay.MORNING].orEmpty()
    val evening = byTimeOfDay[BloodPressureTimeOfDay.EVENING].orEmpty()
    return buildList {
        if (morning.isNotEmpty()) add(windowAverage(BloodPressureTimeFilter.MORNING, morning))
        if (evening.isNotEmpty()) add(windowAverage(BloodPressureTimeFilter.EVENING, evening))
        if (morning.isNotEmpty() && evening.isNotEmpty()) {
            add(windowAverage(BloodPressureTimeFilter.MORNING_AND_EVENING, morning + evening))
        }
    }
}

private fun windowAverage(window: BloodPressureTimeFilter, readings: List<BloodPressureEntry>) =
    BloodPressureWindowAverage(
        window = window,
        systolic = readings.map { it.systolicMmHg }.average(),
        diastolic = readings.map { it.diastolicMmHg }.average(),
        readings = readings.size,
        pulseBpm = readings.mapNotNull { it.pulseBpm }.takeIf { it.isNotEmpty() }?.average(),
    )
