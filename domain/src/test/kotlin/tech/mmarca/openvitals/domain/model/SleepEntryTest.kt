package tech.mmarca.openvitals.domain.model

import com.google.common.truth.Truth.assertThat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Test

class SleepEntryTest {

    private val madrid = ZoneId.of("Europe/Madrid")
    private val day = LocalDate.of(2026, 12, 16)

    @Test
    fun `a night starts the day before, a nap the same day`() {
        val night = SleepEntryTimes(day, LocalTime.of(23, 30), LocalTime.of(7, 15)).toRequest(madrid)
        val nap = SleepEntryTimes(day, LocalTime.of(14, 0), LocalTime.of(14, 40)).toRequest(madrid)

        assertThat(night).isEqualTo(
            SleepWriteRequest(Instant.parse("2026-12-15T22:30:00Z"), Instant.parse("2026-12-16T06:15:00Z")),
        )
        assertThat(nap).isEqualTo(
            SleepWriteRequest(Instant.parse("2026-12-16T13:00:00Z"), Instant.parse("2026-12-16T13:40:00Z")),
        )
    }

    @Test
    fun `two equal times make no session`() {
        assertThat(SleepEntryTimes(day, LocalTime.of(7, 0), LocalTime.of(7, 0)).toRequest(madrid)).isNull()
    }

    @Test
    fun `the night the clocks go back is an hour longer`() {
        val night = SleepEntryTimes(LocalDate.of(2026, 10, 25), LocalTime.of(23, 0), LocalTime.of(7, 0)).toRequest(madrid)!!

        assertThat(Duration.between(night.startTime, night.endTime)).isEqualTo(Duration.ofHours(9))
    }

    @Test
    fun `the form opens on last night, and ends now when it is not seven yet`() {
        assertThat(SleepEntryTimes.lastNight(ZonedDateTime.of(day, LocalTime.of(9, 12, 33), madrid)))
            .isEqualTo(SleepEntryTimes(day, LocalTime.of(23, 0), LocalTime.of(7, 0)))
        assertThat(SleepEntryTimes.lastNight(ZonedDateTime.of(day, LocalTime.of(5, 48, 33), madrid)))
            .isEqualTo(SleepEntryTimes(day, LocalTime.of(23, 0), LocalTime.of(5, 48)))
    }

    @Test
    fun `a stored session fills the form with the times it came from`() {
        val times = SleepEntryTimes(day, LocalTime.of(23, 30), LocalTime.of(7, 15))
        val stored = times.toRequest(madrid)!!

        assertThat(SleepEntryTimes.of(stored.startTime, stored.endTime, madrid)).isEqualTo(times)
    }
}
