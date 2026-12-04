package tech.mmarca.openvitals.domain.medication

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.domain.medical.ManualCode
import tech.mmarca.openvitals.domain.medical.ManualDosage
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualRecordDraft
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medical.canonical
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.at
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.day
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.medication
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.moment
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.plan

class MedicationRecordDraftTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val today = day("2026-03-10")

    private fun MedicationPlan.draft(on: LocalDate = today, words: String = "Every day", stored: ManualRecordDraft? = null) =
        recordDraft(on, madrid, words, stored)

    @Test fun `a daily medication is written with its times and how many a day`() {
        val draft = plan().draft()

        assertEquals(ManualRecordKind.MEDICATION, draft.kind)
        assertEquals("Metformin", draft.name)
        assertEquals("active", draft.status)
        assertEquals(day("2026-03-01"), draft.date)
        assertNull(draft.endDate)
        assertEquals("Every day", draft.detail)
        assertEquals(
            ManualDosage(frequency = "2", period = "1", periodUnit = "d", timesOfDay = listOf(LocalTime.of(8, 0), LocalTime.of(20, 0))),
            draft.dosage,
        )
        assertTrue(draft.isComplete(today))
    }

    @Test fun `days of the week go in the order of the week, by FHIR's codes`() {
        val draft = plan(ScheduleRule.Weekdays(setOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.THURSDAY)), at("09:00")).draft()

        assertEquals(listOf("mon", "thu", "sun"), draft.dosage.daysOfWeek)
        assertEquals("1", draft.dosage.frequency)
        assertEquals("1", draft.dosage.period)
    }

    @Test fun `every third day is a period of three days`() {
        val draft = plan(ScheduleRule.EveryNDays(3, day("2026-03-01")), at("09:00")).draft()

        assertEquals("1", draft.dosage.frequency)
        assertEquals("3", draft.dosage.period)
        assertEquals("d", draft.dosage.periodUnit)
    }

    @Test fun `a cycle is said in words alone, since times by themselves would read as every day`() {
        val draft = plan(ScheduleRule.Cyclic(21, 7, day("2026-03-01")), at("09:00")).draft(words = "21 days on, 7 days off")

        assertEquals("21 days on, 7 days off", draft.detail)
        assertEquals(ManualDosage(periodUnit = "d"), draft.dosage)
    }

    @Test fun `taken as needed says so and gives no times`() {
        val asNeeded = MedicationPlan(
            medication(),
            listOf(ScheduleVersion(moment("2026-03-01T00:00"), ScheduleRule.AsNeeded, asNeededQuantity = 1.0)),
        )

        val dosage = asNeeded.draft(words = "As needed").dosage

        assertTrue(dosage.asNeeded)
        assertEquals("", dosage.frequency)
        assertEquals(emptyList<LocalTime>(), dosage.timesOfDay)
    }

    @Test fun `a dose is an amount for tablets of a plain strength, and left out otherwise`() {
        fun dose(form: MedicationForm, strength: MedicationStrength?, vararg times: DoseTime): Pair<String, String> =
            plan(ScheduleRule.Daily, *times, medication = medication().copy(form = form, strength = strength)).draft().dosage.let { it.dose to it.doseUnit }

        assertEquals("1000" to "mg", dose(MedicationForm.TABLET, MedicationStrength(500.0, "mg"), at("08:00", 2.0), at("20:00", 2.0)))
        assertEquals("250" to "mg", dose(MedicationForm.CAPSULE, MedicationStrength(500.0, "mg"), at("08:00", 0.5)))
        assertEquals("0.25" to "mg", dose(MedicationForm.TABLET, MedicationStrength(0.25, "mg"), at("08:00")))
        // One in the morning and two at night is not one amount.
        assertEquals("" to "", dose(MedicationForm.TABLET, MedicationStrength(500.0, "mg"), at("08:00", 1.0), at("20:00", 2.0)))
        // A liquid's strength is per volume and a cream's a share: neither is what a dose holds.
        assertEquals("" to "", dose(MedicationForm.LIQUID, MedicationStrength(100.0, "mg/ml"), at("08:00")))
        assertEquals("" to "", dose(MedicationForm.TABLET, MedicationStrength(100.0, "mg/ml"), at("08:00")))
        assertEquals("" to "", dose(MedicationForm.CREAM, MedicationStrength(1.0, "%"), at("08:00")))
        assertEquals("" to "", dose(MedicationForm.TABLET, null, at("08:00")))
    }

    @Test fun `the status follows the dates and the archive`() {
        fun status(start: String, end: String? = null, archived: String? = null, on: String = "2026-03-10"): Pair<String, LocalDate?> {
            val medication = medication(start = day(start), end = end?.let(::day)).copy(archivedAt = archived?.let(Instant::parse))
            return plan(medication = medication).draft(on = day(on)).let { it.status to it.endDate }
        }

        assertEquals("active" to null, status("2026-03-01"))
        assertEquals("active" to day("2026-03-10"), status("2026-03-01", end = "2026-03-10"))
        assertEquals("completed" to day("2026-03-09"), status("2026-03-01", end = "2026-03-09"))
        assertEquals("intended" to null, status("2026-03-11"))
        // Archived with no end in sight, or on its last day: it is over. Before its last day: given up.
        assertEquals("completed" to day("2026-03-05"), status("2026-03-01", archived = "2026-03-05T10:00:00Z"))
        assertEquals("completed" to day("2026-03-05"), status("2026-03-01", end = "2026-03-05", archived = "2026-03-05T10:00:00Z"))
        assertEquals("stopped" to day("2026-03-05"), status("2026-03-01", end = "2026-03-20", archived = "2026-03-05T10:00:00Z"))
        assertEquals("completed" to day("2026-03-03"), status("2026-03-01", end = "2026-03-03", archived = "2026-03-05T10:00:00Z"))
        // Archived before it began: no period to end, so the record stays one a form accepts.
        assertEquals("stopped" to null, status("2026-03-20", archived = "2026-03-05T10:00:00Z"))
    }

    @Test fun `the day a medication was archived is the day on the phone's clock`() {
        // Half past midnight in Madrid on the 6th is still the 5th in UTC.
        val archived = medication().copy(archivedAt = Instant.parse("2026-03-05T23:30:00Z"))

        assertEquals(day("2026-03-06"), plan(medication = archived).draft().endDate)
    }

    @Test fun `an archived medication keeps the schedule it last had`() {
        val archived = plan().archived(moment("2026-03-05T10:00"), Instant.parse("2026-03-05T09:00:00Z"))

        assertNull(archived.current)
        assertEquals("2", archived.draft().dosage.frequency)
    }

    @Test fun `what the tracker does not say stays as the record had it`() {
        val stored = ManualRecordDraft(
            kind = ManualRecordKind.MEDICATION,
            name = "Old name",
            status = "on-hold",
            detail = "One after breakfast",
            code = ManualCode("http://www.whocc.no/atc", "A10BA02"),
            reason = "Diabetes",
            dosage = ManualDosage(dose = "5", doseUnit = "ml", route = "oral", frequency = "3", timesOfDay = listOf(LocalTime.NOON)),
        )
        val coded = medication().copy(codings = listOf(MedicationCoding("urn:other", "X1")), note = "With food")

        val draft = plan(medication = coded).draft(stored = stored)

        assertEquals("Metformin", draft.name)
        assertEquals("active", draft.status)
        assertEquals("Every day", draft.detail)
        assertEquals("With food", draft.note)
        assertEquals("Diabetes", draft.reason)
        assertEquals(ManualCode("http://www.whocc.no/atc", "A10BA02"), draft.code)
        assertEquals("oral", draft.dosage.route)
        // The amount and the times are the tracker's to say: what the record had of them goes.
        assertEquals("", draft.dosage.dose)
        assertEquals("2", draft.dosage.frequency)
        assertEquals(listOf(LocalTime.of(8, 0), LocalTime.of(20, 0)), draft.dosage.timesOfDay)
    }

    @Test fun `a code from a register is written when the record has none, and one without a system is not`() {
        val picked = medication().copy(codings = listOf(MedicationCoding(null, "12345"), MedicationCoding("http://www.whocc.no/atc", "A10BA02")))

        assertEquals(ManualCode("http://www.whocc.no/atc", "A10BA02"), plan(medication = picked).draft().code)
        assertNull(plan(medication = medication().copy(codings = listOf(MedicationCoding(null, "12345")))).draft().code)
    }

    @Test fun `the same medication written twice is the same record, so nothing is written again`() {
        val plan = plan(medication = medication().copy(form = MedicationForm.TABLET, strength = MedicationStrength(850.0, "mg"), note = "With food"))
        val first = ManualFhirWriter.resource(plan.draft(), "med-1", today, savedAt = plan.medication.updatedAt)

        val again = ManualFhirWriter.resource(
            plan.draft(stored = ManualFhirWriter.draftOf(ManualRecordKind.MEDICATION, first)),
            "med-1",
            today,
            base = first,
            savedAt = plan.medication.updatedAt,
        )

        assertEquals(first.canonical(), again.canonical())
        assertEquals(
            """{"dosage":[{"doseAndRate":[{"doseQuantity":{"unit":"mg","value":850}}],"text":"Every day",""" +
                """"timing":{"repeat":{"frequency":2,"period":1,"periodUnit":"d","timeOfDay":["08:00:00","20:00:00"]}}}],""" +
                """"effectivePeriod":{"start":"2026-03-01"},"id":"med-1",""" +
                """"medicationCodeableConcept":{"text":"Metformin"},""" +
                """"meta":{"lastUpdated":"2026-03-01T09:00:00Z","source":"openvitals://manual"},""" +
                """"note":[{"text":"With food"}],"resourceType":"MedicationStatement","status":"active",""" +
                """"subject":{"reference":"Patient/self"}}""",
            first.canonical(),
        )
    }
}
