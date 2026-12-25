package tech.mmarca.openvitals.data.repository.contract

import kotlinx.coroutines.flow.Flow
import tech.mmarca.openvitals.core.period.PeriodRangePreferenceKey
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.core.period.WeekPeriodMode

/**
 * The period a metric screen shows: the range it was last on, and where its weeks start.
 *
 * A screen needs these four members, not the whole [tech.mmarca.openvitals.data.repository.PreferencesRepository].
 */
interface PeriodPreferences {

    /** Calendar periods or rolling ones, and the day a week starts on. */
    val weekPeriodMode: WeekPeriodMode

    /** Emits on every change, starting with the current value. */
    val weekPeriodModeFlow: Flow<WeekPeriodMode>

    /** The range this screen was last on, or the key's default. */
    fun timeRangeFor(key: PeriodRangePreferenceKey): TimeRange

    fun setTimeRangeFor(key: PeriodRangePreferenceKey, range: TimeRange)
}
