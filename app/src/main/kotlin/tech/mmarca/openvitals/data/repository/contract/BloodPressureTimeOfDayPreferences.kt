package tech.mmarca.openvitals.data.repository.contract

import kotlinx.coroutines.flow.Flow
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeWindows

/** The hours that count as morning and evening for blood pressure, and the screen's last filter. */
interface BloodPressureTimeOfDayPreferences {

    var bloodPressureTimeWindows: BloodPressureTimeWindows

    /** Emits on every change, starting with the current value. */
    val bloodPressureTimeWindowsFlow: Flow<BloodPressureTimeWindows>

    /** The blood pressure screen's last choice. The report builder keeps its own. */
    var bloodPressureTimeFilter: BloodPressureTimeFilter

    /** Emits on every change, starting with the current value. */
    val bloodPressureTimeFilterFlow: Flow<BloodPressureTimeFilter>
}
