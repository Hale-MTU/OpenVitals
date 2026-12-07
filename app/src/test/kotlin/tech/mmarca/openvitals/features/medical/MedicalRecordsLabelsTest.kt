package tech.mmarca.openvitals.features.medical

import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Test
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.medical.FhirDate
import tech.mmarca.openvitals.domain.medical.SummaryField

class MedicalRecordsLabelsTest {

    private val formatters = DateTimeFormatterProvider()

    @Test
    fun `days and times of a dosage read in the locale, and what is not a day or a time shows as written`() {
        val spanish = DateTimeFormatterProvider { Locale.forLanguageTag("es-ES") }

        assertThat(dayNames(listOf("mon", "thu", "someday"), Locale.ENGLISH)).isEqualTo("Mon, Thu, someday")
        assertThat(dayNames(listOf("sat"), Locale.forLanguageTag("es-ES"))).isEqualTo("sáb")
        assertThat(dayNames(emptyList(), Locale.ENGLISH)).isNull()
        assertThat(clockTimes(listOf("08:00:00", "20:30:00", "morning"), spanish.shortTime())).isEqualTo("8:00, 20:30, morning")
        assertThat(clockTimes(emptyList(), spanish.shortTime())).isNull()
    }

    @Test
    fun `a timing's parts make one line that starts with a capital`() {
        assertThat(timingPhrase(listOf("2 times every day", "Mon, Thu", "As needed"), Locale.ENGLISH)).isEqualTo("2 times every day · Mon, Thu · As needed")
        assertThat(timingPhrase(listOf("every 8 hours"), Locale.ENGLISH)).isEqualTo("Every 8 hours")
        assertThat(timingPhrase(listOf("каждый день"), Locale.forLanguageTag("ru"))).isEqualTo("Каждый день")
        assertThat(timingPhrase(listOf("毎日2回"), Locale.JAPANESE)).isEqualTo("毎日2回")
    }

    @Test
    fun `a code system shows its short name`() {
        assertThat(codeSystemLabel("http://snomed.info/sct")).isEqualTo("SNOMED CT")
        assertThat(codeSystemLabel("http://loinc.org/")).isEqualTo("LOINC")
        assertThat(codeSystemLabel("http://terminology.hl7.org/CodeSystem/v3-ActCode")).isEqualTo("v3-ActCode")
        assertThat(codeSystemLabel("urn:oid:2.16.840.1.113883.6.73")).isEqualTo("2.16.840.1.113883.6.73")
    }

    @Test
    fun `a full date uses the locale's format and a partial one shows as written`() {
        assertThat(FhirDate("2019-03-14").displayText(formatters.mediumDate()))
            .isEqualTo(formatters.mediumDate().format(LocalDate.of(2019, 3, 14)))
        assertThat(FhirDate("2015-06").displayText(formatters.mediumDate())).isEqualTo("2015-06")
        assertThat(dateFieldText(SummaryField.ONSET, "2005", formatters)).isEqualTo("2005")
    }

    @Test
    fun `a period's ends are formatted in local time, and other fields are left alone`() {
        val start = "2024-01-20T09:00:00Z"
        val expected = formatters.mediumDateTime().format(OffsetDateTime.parse(start).atZoneSameInstant(ZoneId.systemDefault()))

        assertThat(dateFieldText(SummaryField.PERIOD, "$start – 2024", formatters)).isEqualTo("$expected – 2024")
        assertThat(dateFieldText(SummaryField.LOT_NUMBER, "2024-01-20", formatters)).isEqualTo("2024-01-20")
    }

    @Test
    fun `a visit's date shows its time on the phone's clock, and another record keeps the day as written`() {
        val start = "2024-01-20T09:30:00+01:00"
        val local = OffsetDateTime.parse(start).atZoneSameInstant(ZoneId.systemDefault())
        val day = formatters.mediumDate().format(LocalDate.of(2024, 1, 20))

        assertThat(FhirDate(start).recordDateText("Encounter", formatters)).isEqualTo(formatters.mediumDateTime().format(local))
        assertThat(FhirDate("2024-01-20").recordDateText("Encounter", formatters)).isEqualTo(day)
        assertThat(FhirDate(start).recordDateText("Observation", formatters)).isEqualTo(day)
    }

    @Test
    fun `a visit stamped at midnight by its own clock shows the day it names, never the day before`() {
        val day = formatters.mediumDate().format(LocalDate.of(2026, 8, 14))

        // As an Estonian clinic stamps a visit: west of Tallinn this instant falls on the 13th.
        assertThat(FhirDate("2026-08-14T00:00:00+03:00").recordDateText("Encounter", formatters)).isEqualTo(day)
        assertThat(FhirDate("2026-08-14T00:00:00Z").recordDateText("Encounter", formatters)).isEqualTo(day)
        assertThat(FhirDate("2026-08-14T00:00").recordDateText("Encounter", formatters)).isEqualTo(day)
    }
}
