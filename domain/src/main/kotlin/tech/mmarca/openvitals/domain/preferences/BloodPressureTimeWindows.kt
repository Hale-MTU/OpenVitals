package tech.mmarca.openvitals.domain.preferences

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Hours of the day from [start] up to, not including, [end]. An [end] before [start] passes
 * midnight; equal ends are the whole day.
 */
data class DailyTimeWindow(val start: LocalTime, val end: LocalTime) {

    operator fun contains(time: LocalTime): Boolean = when {
        start == end -> true
        start < end -> time >= start && time < end
        else -> time >= start || time < end
    }
}

/** The two parts of the day home blood pressure is read in. */
enum class BloodPressureTimeOfDay {
    MORNING,
    EVENING,
}

/**
 * The hours the user counts as morning and as evening. The defaults are the hours Omron
 * monitors take for their morning and evening averages. Where the two overlap, morning wins.
 */
data class BloodPressureTimeWindows(
    val morning: DailyTimeWindow = DefaultMorning,
    val evening: DailyTimeWindow = DefaultEvening,
) {

    /** Null for a time in neither window. */
    fun timeOfDay(time: LocalTime): BloodPressureTimeOfDay? = when (time) {
        in morning -> BloodPressureTimeOfDay.MORNING
        in evening -> BloodPressureTimeOfDay.EVENING
        else -> null
    }

    fun timeOfDay(instant: Instant, zone: ZoneId): BloodPressureTimeOfDay? =
        timeOfDay(instant.atZone(zone).toLocalTime())

    fun window(timeOfDay: BloodPressureTimeOfDay): DailyTimeWindow = when (timeOfDay) {
        BloodPressureTimeOfDay.MORNING -> morning
        BloodPressureTimeOfDay.EVENING -> evening
    }

    companion object {
        val DefaultMorning = DailyTimeWindow(LocalTime.of(4, 0), LocalTime.of(12, 0))
        val DefaultEvening = DailyTimeWindow(LocalTime.of(19, 0), LocalTime.of(2, 0))
        val Default = BloodPressureTimeWindows()
    }
}

/** Which readings the blood pressure screen and report keep. */
enum class BloodPressureTimeFilter {
    ALL_DAY,
    MORNING_AND_EVENING,
    MORNING,
    EVENING,
    ;

    fun keeps(timeOfDay: BloodPressureTimeOfDay?): Boolean = when (this) {
        ALL_DAY -> true
        MORNING_AND_EVENING -> timeOfDay != null
        MORNING -> timeOfDay == BloodPressureTimeOfDay.MORNING
        EVENING -> timeOfDay == BloodPressureTimeOfDay.EVENING
    }
}
