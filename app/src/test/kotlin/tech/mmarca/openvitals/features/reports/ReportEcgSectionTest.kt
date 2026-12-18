package tech.mmarca.openvitals.features.reports

import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test
import tech.mmarca.openlink.OpenLinkEcgRecording

/** The report's ECGs: those started on the range's days in the person's zone, oldest first, with a sample to draw. */
class ReportEcgSectionTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun at(day: Int, hour: Int) = LocalDate.of(2026, 12, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun ecg(millis: Long, rate: Int = 500, trace: ShortArray = ShortArray(3)) = OpenLinkEcgRecording(millis, "w1", rate, trace, 60, null)

    @Test
    fun `only the range's days count, in the person's zone, oldest first`() {
        val recordings = listOf(ecg(at(7, 23)), ecg(at(3, 0)), ecg(at(2, 23)), ecg(at(8, 0)), ecg(at(5, 12), rate = 0),
            ecg(at(6, 9), trace = ShortArray(3) { Short.MIN_VALUE }))

        val section = ecgSection(recordings, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 7), zone)

        assertThat(section.recordings.map { it.start.toEpochMilli() }).containsExactly(at(3, 0), at(7, 23)).inOrder()
    }
}
