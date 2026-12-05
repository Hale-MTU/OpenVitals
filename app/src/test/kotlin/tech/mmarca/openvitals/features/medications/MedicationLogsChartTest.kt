package tech.mmarca.openvitals.features.medications

import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import java.util.Locale
import org.junit.Test
import tech.mmarca.healthcalculations.model.DatePeriod
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.domain.medication.PeriodCounts

/** The bars of the logs chart, what is written under them, and the colours a medication can have. */
class MedicationLogsChartTest {

    private fun day(text: String) = LocalDate.parse(text)

    @Test
    fun `a month has a bar for every day, with or without a dose`() {
        val perDay = mapOf(day("2026-02-03") to PeriodCounts(taken = 2), day("2026-02-28") to PeriodCounts(skipped = 1))

        val bars = MedicationsPresentationMapper.logsBars(perDay, DatePeriod(day("2026-02-01"), day("2026-02-28")), TimeRange.MONTH)

        assertThat(bars).hasSize(28)
        assertThat(bars[2]).isEqualTo(LogsBar(day("2026-02-03"), PeriodCounts(taken = 2)))
        assertThat(bars[1].counts).isEqualTo(PeriodCounts())
        assertThat(bars.total()).isEqualTo(PeriodCounts(taken = 2, skipped = 1))
    }

    @Test
    fun `a year has a bar for every month, holding its days`() {
        val perDay = mapOf(
            day("2026-01-05") to PeriodCounts(taken = 1),
            day("2026-01-31") to PeriodCounts(taken = 1, notLogged = 1),
            day("2026-03-10") to PeriodCounts(skipped = 2),
        )

        val bars = MedicationsPresentationMapper.logsBars(perDay, DatePeriod(day("2026-01-01"), day("2026-12-31")), TimeRange.YEAR)

        assertThat(bars.map { it.start.monthValue }).containsExactlyElementsIn(1..12).inOrder()
        assertThat(bars.map { it.counts }.take(3))
            .containsExactly(PeriodCounts(taken = 2, notLogged = 1), PeriodCounts(), PeriodCounts(skipped = 2)).inOrder()
    }

    @Test
    fun `a week is labelled by weekday, a year by month, and a month every seventh day`() {
        val monday = LogsBar(day("2026-03-09"), PeriodCounts())

        assertThat(barLabel(0, monday, TimeRange.WEEK, Locale.ENGLISH)).isEqualTo("M")
        assertThat(barLabel(2, monday, TimeRange.YEAR, Locale.ENGLISH)).isEqualTo("M")
        assertThat(barLabel(7, monday, TimeRange.MONTH, Locale.ENGLISH)).isEqualTo("9")
        assertThat(barLabel(8, monday, TimeRange.MONTH, Locale.ENGLISH)).isNull()
    }

    @Test
    fun `a colour is found by its name, and a name unknown here is no colour`() {
        assertThat(MedicationColors.map { it.first }).containsNoDuplicates()
        assertThat(MedicationColors.map { it.second }).containsNoDuplicates()
        assertThat(medicationColor("teal")).isNotNull()
        assertThat(medicationColor("chartreuse")).isNull()
        assertThat(medicationColor(null)).isNull()
    }
}
