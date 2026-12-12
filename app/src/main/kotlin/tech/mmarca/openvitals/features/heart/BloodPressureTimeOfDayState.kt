package tech.mmarca.openvitals.features.heart

import androidx.compose.runtime.Immutable
import java.time.ZoneId
import tech.mmarca.healthcalculations.model.BloodPressureEntry
import tech.mmarca.openvitals.domain.model.BloodPressureWindowAverage
import tech.mmarca.openvitals.domain.model.bloodPressureWindowAverages
import tech.mmarca.openvitals.domain.model.inTimeOfDay
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows

/**
 * The blood pressure readings the chosen filter keeps, for the period, the one before it and the
 * baseline, so every comparison is between like readings.
 */
@Immutable
data class BloodPressureShownReadings(
    val current: List<BloodPressureEntry> = emptyList(),
    val previous: List<BloodPressureEntry> = emptyList(),
    val baseline: List<BloodPressureEntry> = emptyList(),
    /** From every reading in the period, whatever the filter: the card compares the two windows. */
    val windowAverages: List<BloodPressureWindowAverage> = emptyList(),
)

internal fun bloodPressureShownReadings(
    current: List<BloodPressureEntry>,
    previous: List<BloodPressureEntry>,
    baseline: List<BloodPressureEntry>,
    filter: BloodPressureTimeFilter,
    windows: BloodPressureTimeWindows,
    zone: ZoneId,
): BloodPressureShownReadings =
    BloodPressureShownReadings(
        current = current.inTimeOfDay(filter, windows, zone),
        previous = previous.inTimeOfDay(filter, windows, zone),
        baseline = baseline.inTimeOfDay(filter, windows, zone),
        windowAverages = bloodPressureWindowAverages(current, windows, zone),
    )
