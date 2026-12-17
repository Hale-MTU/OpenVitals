package tech.mmarca.openvitals.domain.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** A typed sleep session: its span. It has no stages, so Health Connect counts all of it as sleep. */
data class SleepWriteRequest(
    val startTime: Instant,
    val endTime: Instant,
)

/** A typed session ends less than a day after it starts, so its two times say which days they are on. */
val MaxSleepEntrySpan: Duration = Duration.ofDays(1)

/**
 * The times of the sleep form: the day the user woke up, and two clock times. The form asks for one
 * day only: falling asleep is the last time the clock showed [fellAsleep] before waking up.
 */
data class SleepEntryTimes(
    val wakeDate: LocalDate,
    val fellAsleep: LocalTime,
    val wokeUp: LocalTime,
) {
    /** The session in [zone], or null when the two times are the same, which says nothing. */
    fun toRequest(zone: ZoneId): SleepWriteRequest? {
        if (fellAsleep == wokeUp) return null
        val startDate = if (fellAsleep < wokeUp) wakeDate else wakeDate.minusDays(1)
        val start = startDate.atTime(fellAsleep).atZone(zone).toInstant()
        val end = wakeDate.atTime(wokeUp).atZone(zone).toInstant()
        // A clock change can fold two different times into one instant.
        return SleepWriteRequest(start, end).takeIf { start.isBefore(end) }
    }

    companion object {
        /** What the form opens on: last night from 23:00 to 07:00, or to [now] when it is earlier than that. */
        fun lastNight(now: ZonedDateTime): SleepEntryTimes = SleepEntryTimes(
            wakeDate = now.toLocalDate(),
            fellAsleep = LocalTime.of(23, 0),
            wokeUp = minOf(LocalTime.of(7, 0), now.toLocalTime().withSecond(0).withNano(0)),
        )

        /** The form's times for a stored session from [start] to [end], as the clock in [zone] showed them. */
        fun of(start: Instant, end: Instant, zone: ZoneId): SleepEntryTimes {
            val wokeUp = end.atZone(zone)
            return SleepEntryTimes(
                wakeDate = wokeUp.toLocalDate(),
                fellAsleep = start.atZone(zone).toLocalTime(),
                wokeUp = wokeUp.toLocalTime(),
            )
        }
    }
}
