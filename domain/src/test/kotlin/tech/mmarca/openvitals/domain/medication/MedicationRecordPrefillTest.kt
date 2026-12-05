package tech.mmarca.openvitals.domain.medication

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openvitals.domain.medical.ManualCode
import tech.mmarca.openvitals.domain.medical.ManualDosage
import tech.mmarca.openvitals.domain.medical.ManualRecordDraft
import tech.mmarca.openvitals.domain.medical.ManualRecordKind

/** What a medical record gives the editor when its medication is tracked: what it says, and nothing it does not. */
class MedicationRecordPrefillTest {

    private fun record(dosage: ManualDosage = ManualDosage(), detail: String = "", note: String = "") =
        ManualRecordDraft(ManualRecordKind.MEDICATION, name = " Metformin ", detail = detail, note = note, dosage = dosage)

    @Test fun `the name, the dates and the code come across`() {
        val prefill = record().copy(
            date = LocalDate.of(2026, 3, 1),
            endDate = LocalDate.of(2026, 6, 1),
            code = ManualCode("http://www.whocc.no/atc", " A10BA02 "),
        ).trackingPrefill()

        assertEquals("Metformin", prefill.name)
        assertEquals(LocalDate.of(2026, 3, 1), prefill.startDate)
        assertEquals(LocalDate.of(2026, 6, 1), prefill.endDate)
        assertEquals(MedicationCoding("http://www.whocc.no/atc", "A10BA02"), prefill.coding)
    }

    @Test fun `the dosage as the record words it is kept in the note, under the record's own`() {
        assertEquals("Since the check-up\nOne with breakfast", record(detail = " One with breakfast ", note = "Since the check-up").trackingPrefill().note)
        assertEquals("One with breakfast", record(detail = "One with breakfast").trackingPrefill().note)
        assertEquals("", record().trackingPrefill().note)
    }

    @Test fun `a record that says nothing of when gives no days and no times`() {
        val prefill = record().trackingPrefill()

        assertEquals(emptySet<DayOfWeek>(), prefill.days)
        assertNull(prefill.everyDays)
        assertEquals(emptyList<LocalTime>(), prefill.times)
        assertEquals(false, prefill.asNeeded)
    }

    @Test fun `times of day come in the order of the day, to the minute, each once`() {
        val times = listOf(LocalTime.of(20, 0, 30), LocalTime.of(8, 0), LocalTime.of(20, 0))

        assertEquals(listOf(LocalTime.of(8, 0), LocalTime.of(20, 0)), record(ManualDosage(timesOfDay = times)).trackingPrefill().times)
    }

    @Test fun `days of the week are read from FHIR's codes, and one it does not have is left out`() {
        val prefill = record(ManualDosage(daysOfWeek = listOf("mon", "THU", "someday"))).trackingPrefill()

        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), prefill.days)
    }

    @Test fun `once every few days or weeks is an interval in days, and anything else is not guessed`() {
        fun every(frequency: String, period: String, unit: String) =
            record(ManualDosage(frequency = frequency, period = period, periodUnit = unit)).trackingPrefill().everyDays

        assertEquals(3, every("1", "3", "d"))
        assertEquals(14, every("1", "2", "wk"))
        assertEquals(7, every("1", "1", "wk"))
        // Every day is the editor's own first choice, not an interval.
        assertNull(every("1", "1", "d"))
        // Twice in three days does not say on which days, a month has no fixed length, and hours are within a day.
        assertNull(every("2", "3", "d"))
        assertNull(every("1", "1", "mo"))
        assertNull(every("1", "8", "h"))
        assertNull(every("1", "0.5", "d"))
        assertNull(every("1", "400", "d"))
    }

    @Test fun `a dose with a plain unit is offered as the strength, and one without is not`() {
        fun strength(dose: String, unit: String) = record(ManualDosage(dose = dose, doseUnit = unit)).trackingPrefill().strength

        assertEquals(MedicationStrength(500.0, "mg"), strength("500", " mg "))
        assertEquals(MedicationStrength(0.5, "g"), strength("0,5", "g"))
        assertNull(strength("500", ""))
        assertNull(strength("5", "mg/ml"))
        assertNull(strength("1", "%"))
        assertNull(strength("two", "mg"))
        assertNull(strength("0", "mg"))
    }

    @Test fun `taken as needed is said so`() {
        assertEquals(true, record(ManualDosage(asNeeded = true)).trackingPrefill().asNeeded)
    }
}
