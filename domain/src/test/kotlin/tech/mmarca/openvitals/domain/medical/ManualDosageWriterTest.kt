package tech.mmarca.openvitals.domain.medical

import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import tech.mmarca.openvitals.domain.medical.FhirTestFiles.json

/** A medication's dosage is written as FHIR R4 can hold it, and an edit keeps what the form does not show. */
class ManualDosageWriterTest {

    private val today = LocalDate.of(2026, 9, 29)

    private fun write(draft: ManualRecordDraft, base: JsonObject? = null) = ManualFhirWriter.resource(draft, "id-1", today, base)

    private val amoxicillin = ManualRecordDraft(
        ManualRecordKind.MEDICATION,
        name = "Amoxicillin",
        status = "completed",
        date = LocalDate.of(2026, 9, 20),
        endDate = LocalDate.of(2026, 9, 27),
        detail = "One capsule every 8 hours",
        reason = "Sinusitis",
        dosage = ManualDosage(dose = "1", doseUnit = "capsule", frequency = "1", period = "8", periodUnit = "h", route = "Oral"),
    )

    @Test
    fun `a medication says how much, how often, by which route, until when and why`() {
        val record = write(amoxicillin)

        assertThat(record.obj("effectivePeriod")).isEqualTo(json("""{"start":"2026-09-20","end":"2026-09-27"}"""))
        assertThat(record.objects("reasonCode")).containsExactly(json("""{"text":"Sinusitis"}"""))
        assertThat(record.objects("dosage")).containsExactly(
            json(
                """{"text":"One capsule every 8 hours","timing":{"repeat":{"frequency":1,"period":8,"periodUnit":"h"}},
                   "route":{"text":"Oral"},"doseAndRate":[{"doseQuantity":{"value":1,"unit":"capsule"}}]}""",
            ),
        )
    }

    @Test
    fun `days and times are FHIR's day codes and times to the second, and as needed is a plain mark`() {
        val record = write(
            ManualRecordDraft(
                ManualRecordKind.MEDICATION,
                name = "Ibuprofen",
                dosage = ManualDosage(
                    daysOfWeek = listOf("mon", "thu"),
                    timesOfDay = listOf(LocalTime.of(8, 0), LocalTime.of(20, 30)),
                    asNeeded = true,
                ),
            ),
        )

        assertThat(record.objects("dosage")).containsExactly(
            json("""{"timing":{"repeat":{"dayOfWeek":["mon","thu"],"timeOfDay":["08:00:00","20:30:00"]}},"asNeededBoolean":true}"""),
        )
    }

    @Test
    fun `a dosage writes only elements FHIR R4 gives it, and a period never goes without its unit`() {
        val dosage = write(amoxicillin.copy(dosage = amoxicillin.dosage.copy(asNeeded = true, daysOfWeek = listOf("mon"), timesOfDay = listOf(LocalTime.NOON))))
            .objects("dosage").single()
        val repeat = dosage.obj("timing")!!.obj("repeat")!!

        assertThat(dosage.keys - R4Dosage).isEmpty()
        assertThat(dosage.obj("timing")!!.keys - setOf("event", "repeat", "code")).isEmpty()
        assertThat(repeat.keys - R4TimingRepeat).isEmpty()
        assertThat(repeat.keys).containsAtLeast("period", "periodUnit")
        assertThat(dosage.objects("doseAndRate").single().keys - R4DoseAndRate).isEmpty()
        assertThat(repeat.string("periodUnit")).isIn(listOf("s", "min", "h", "d", "wk", "mo", "a"))
    }

    @Test
    fun `a prescription carries the same dosage as how to take it`() {
        val record = write(
            ManualRecordDraft(
                ManualRecordKind.PRESCRIPTION,
                name = "Amoxicillin 500 mg",
                detail = "Three a day",
                reason = "Sinusitis",
                dosage = ManualDosage(frequency = "3"),
            ),
        )

        assertThat(record.objects("dosageInstruction")).containsExactly(
            json("""{"text":"Three a day","timing":{"repeat":{"frequency":3,"period":1,"periodUnit":"d"}}}"""),
        )
        assertThat(record.objects("reasonCode")).containsExactly(json("""{"text":"Sinusitis"}"""))
        assertThat(record.keys).doesNotContain("effectivePeriod")
    }

    @Test
    fun `an edit keeps every part of a dosage the form does not show`() {
        val stored = json(
            """{"resourceType":"MedicationStatement","id":"id-1","meta":{"source":"openvitals://manual"},"status":"active",
               "medicationCodeableConcept":{"text":"Amoxicillin"},"subject":{"reference":"Patient/self"},
               "effectivePeriod":{"start":"2026-09-20T08:00:00+02:00","end":"2026-09-27"},
               "reasonCode":[{"coding":[{"system":"http://snomed.info/sct","code":"36971009","display":"Sinusitis"}]},{"text":"Fever"}],
               "dosage":[
                 {"sequence":1,"text":"One capsule every 8 hours","patientInstruction":"With water","site":{"text":"Mouth"},
                  "timing":{"repeat":{"frequency":1,"period":8,"periodUnit":"h","boundsDuration":{"value":7,"unit":"d"}},"code":{"text":"Q8H"}},
                  "route":{"coding":[{"system":"http://snomed.info/sct","code":"26643006"}],"text":"Oral"},
                  "doseAndRate":[{"type":{"text":"ordered"},"doseQuantity":{"value":1,"unit":"capsule","system":"http://unitsofmeasure.org","code":"{capsule}"}},
                                 {"rateQuantity":{"value":1,"unit":"h"}}]},
                 {"sequence":2,"text":"Then stop"}]}""",
        )
        val draft = ManualFhirWriter.draftOf(ManualRecordKind.MEDICATION, stored)

        val edited = write(draft.copy(dosage = draft.dosage.copy(dose = "2", frequency = "2", period = "1", periodUnit = "d")), base = stored)
        val first = edited.objects("dosage").first()

        assertThat(edited.obj("effectivePeriod")).isEqualTo(json("""{"start":"2026-09-20T08:00:00+02:00","end":"2026-09-27"}"""))
        assertThat(edited.objects("reasonCode")).isEqualTo(stored.objects("reasonCode"))
        assertThat(edited.objects("dosage")).hasSize(2)
        assertThat(edited.objects("dosage").last()).isEqualTo(json("""{"sequence":2,"text":"Then stop"}"""))
        assertThat(first.string("patientInstruction")).isEqualTo("With water")
        assertThat(first.obj("site")).isEqualTo(json("""{"text":"Mouth"}"""))
        assertThat(first.obj("route")).isEqualTo(stored.objects("dosage").first().obj("route"))
        assertThat(first.obj("timing")).isEqualTo(
            json("""{"repeat":{"boundsDuration":{"value":7,"unit":"d"},"frequency":2,"period":1,"periodUnit":"d"},"code":{"text":"Q8H"}}"""),
        )
        assertThat(first.objects("doseAndRate")).containsExactly(
            json("""{"type":{"text":"ordered"},"doseQuantity":{"value":2,"unit":"capsule","system":"http://unitsofmeasure.org","code":"{capsule}"}}"""),
            json("""{"rateQuantity":{"value":1,"unit":"h"}}"""),
        ).inOrder()
    }

    @Test
    fun `a field the user clears goes, and what was beside it stays`() {
        val stored = write(amoxicillin).let { record ->
            val dosage = json("""{"text":"One capsule","site":{"text":"Mouth"},"asNeededCodeableConcept":{"text":"Pain"}}""")
            JsonObject(record + ("dosage" to JsonArray(listOf(dosage))))
        }
        val draft = ManualFhirWriter.draftOf(ManualRecordKind.MEDICATION, stored)

        val kept = write(draft, base = stored)
        val cleared = write(draft.copy(detail = "", endDate = null, reason = "", dosage = ManualDosage()), base = stored)

        assertThat(draft.dosage.asNeeded).isTrue()
        assertThat(kept.objects("dosage").single().obj("asNeededCodeableConcept")).isEqualTo(json("""{"text":"Pain"}"""))
        assertThat(kept.objects("dosage").single().keys).doesNotContain("asNeededBoolean")
        assertThat(cleared.objects("dosage")).containsExactly(json("""{"site":{"text":"Mouth"}}"""))
        assertThat(cleared.obj("effectivePeriod")).isEqualTo(json("""{"start":"2026-09-20"}"""))
        assertThat(cleared.keys).doesNotContain("reasonCode")
    }

    @Test
    fun `a changed unit or route drops the code that named the old one`() {
        val stored = json(
            """{"resourceType":"MedicationStatement","dosage":[{"route":{"coding":[{"code":"26643006"}],"text":"Oral"},
               "doseAndRate":[{"doseRange":{"low":{"value":1},"high":{"value":2}}},{"doseQuantity":{"value":5,"unit":"ml","code":"mL"}}]}]}""",
        )
        val draft = ManualFhirWriter.draftOf(ManualRecordKind.MEDICATION, stored).copy(name = "Syrup")

        val untouched = write(draft, base = stored).objects("dosage").single()
        val changed = write(draft.copy(dosage = ManualDosage(dose = "2,5", doseUnit = "mg", route = "Nasal")), base = stored).objects("dosage").single()

        assertThat(draft.dosage.dose).isEmpty()
        assertThat(untouched).isEqualTo(stored.objects("dosage").single())
        assertThat(changed.obj("route")).isEqualTo(json("""{"text":"Nasal"}"""))
        assertThat(changed.objects("doseAndRate").first()).isEqualTo(json("""{"doseQuantity":{"value":2.5,"unit":"mg"}}"""))
        assertThat(changed.objects("doseAndRate")).hasSize(2)
    }

    @Test
    fun `a stored dosage reads back into the same form, and a period alone is once in it`() {
        val draft = amoxicillin.copy(
            note = "With food",
            dosage = amoxicillin.dosage.copy(daysOfWeek = listOf("mon", "fri"), timesOfDay = listOf(LocalTime.of(8, 0)), asNeeded = true),
        )
        val prescription = ManualRecordDraft(
            ManualRecordKind.PRESCRIPTION,
            name = "Amoxicillin",
            reason = "Sinusitis",
            dosage = ManualDosage(dose = "0.5", doseUnit = "tablet", frequency = "2", period = "1", periodUnit = "wk"),
        )
        val periodAlone = json("""{"resourceType":"MedicationStatement","dosage":[{"timing":{"repeat":{"period":8,"periodUnit":"h"}}}]}""")

        assertThat(ManualFhirWriter.draftOf(ManualRecordKind.MEDICATION, write(draft))).isEqualTo(draft)
        assertThat(ManualFhirWriter.draftOf(ManualRecordKind.PRESCRIPTION, write(prescription))).isEqualTo(prescription)
        assertThat(ManualFhirWriter.draftOf(ManualRecordKind.MEDICATION, periodAlone).dosage)
            .isEqualTo(ManualDosage(frequency = "1", period = "8", periodUnit = "h"))
    }

    @Test
    fun `a medication ends after it starts, and a typed dose or frequency is a number above zero`() {
        val draft = ManualRecordDraft(ManualRecordKind.MEDICATION, name = "Statin", date = LocalDate.of(2026, 9, 1))
        fun complete(dosage: ManualDosage) = draft.copy(dosage = dosage).isComplete(today)

        assertThat(draft.copy(endDate = LocalDate.of(2026, 8, 31)).isComplete(today)).isFalse()
        assertThat(draft.copy(endDate = LocalDate.of(2026, 9, 1)).isComplete(today)).isTrue()
        // An end still ahead is when the course is due to finish.
        assertThat(draft.copy(endDate = today.plusDays(30)).isComplete(today)).isTrue()
        assertThat(complete(ManualDosage(dose = "1,5", frequency = "2"))).isTrue()
        assertThat(complete(ManualDosage(dose = "one"))).isFalse()
        assertThat(complete(ManualDosage(dose = "0"))).isFalse()
        assertThat(complete(ManualDosage(frequency = "0"))).isFalse()
        assertThat(complete(ManualDosage(frequency = "2", period = ""))).isFalse()
        // A dosage means nothing on a kind that has none.
        assertThat(ManualRecordDraft(ManualRecordKind.CONDITION, name = "Asthma", dosage = ManualDosage(dose = "x")).isComplete(today)).isTrue()
    }

    private companion object {
        /** The elements FHIR R4 defines on Dosage, Timing.repeat and Dosage.doseAndRate, from hl7.org/fhir/R4. */
        val R4Dosage = setOf(
            "sequence", "text", "additionalInstruction", "patientInstruction", "timing", "asNeededBoolean", "asNeededCodeableConcept",
            "site", "route", "method", "doseAndRate", "maxDosePerPeriod", "maxDosePerAdministration", "maxDosePerLifetime",
        )
        val R4TimingRepeat = setOf(
            "boundsDuration", "boundsRange", "boundsPeriod", "count", "countMax", "duration", "durationMax", "durationUnit",
            "frequency", "frequencyMax", "period", "periodMax", "periodUnit", "dayOfWeek", "timeOfDay", "when", "offset",
        )
        val R4DoseAndRate = setOf("type", "doseRange", "doseQuantity", "rateRatio", "rateRange", "rateQuantity")
    }
}
