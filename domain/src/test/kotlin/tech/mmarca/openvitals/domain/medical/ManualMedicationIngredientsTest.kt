package tech.mmarca.openvitals.domain.medical

import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import tech.mmarca.openvitals.domain.model.NutritionNutrient

/** A medication's nutrients are its own Medication's ingredients, which the statement points at, and they read back as they were written. */
class ManualMedicationIngredientsTest {

    private val today = LocalDate.of(2026, 12, 12)
    private val tablet = ManualRecordDraft(
        ManualRecordKind.MEDICATION,
        name = "Vitamin D3",
        date = today,
        code = ManualCode("http://www.whocc.no/atc", "A11CC05"),
        nutrients = mapOf(NutritionNutrient.VITAMIN_D to 0.000025, NutritionNutrient.CALCIUM to 0.5, NutritionNutrient.ENERGY to 4.0),
    )

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `each nutrient is an ingredient in its own code, with its strength per one unit in the unit its label prints`() {
        val medication = ManualFhirWriter.medication(tablet, "d3")!!

        assertThat(medication.string("resourceType")).isEqualTo("Medication")
        assertThat(medication.string("id")).isEqualTo("d3")
        assertThat(medication.obj("code").toString()).isEqualTo("""{"coding":[{"system":"http://www.whocc.no/atc","code":"A11CC05"}],"text":"Vitamin D3"}""")
        assertThat(medication.objects("ingredient").map { it.toString() }).containsExactly(
            """{"itemCodeableConcept":{"coding":[{"system":"${ManualMedicationIngredients.NutrientSystem}","code":"ENERGY","display":"Energy"}],""" +
                """"text":"Energy"},"strength":{"numerator":{"value":4,"unit":"kcal","system":"http://unitsofmeasure.org","code":"kcal"},""" +
                """"denominator":{"value":1}}}""",
            """{"itemCodeableConcept":{"coding":[{"system":"${ManualMedicationIngredients.NutrientSystem}","code":"VITAMIN_D","display":"Vitamin D"}],""" +
                """"text":"Vitamin D"},"strength":{"numerator":{"value":25,"unit":"µg","system":"http://unitsofmeasure.org","code":"ug"},""" +
                """"denominator":{"value":1}}}""",
            """{"itemCodeableConcept":{"coding":[{"system":"${ManualMedicationIngredients.NutrientSystem}","code":"CALCIUM","display":"Calcium"}],""" +
                """"text":"Calcium"},"strength":{"numerator":{"value":500,"unit":"mg","system":"http://unitsofmeasure.org","code":"mg"},""" +
                """"denominator":{"value":1}}}""",
        ).inOrder()
        assertThat(ManualMedicationIngredients.nutrientsOf(medication)).isEqualTo(tablet.nutrients)
    }

    @Test
    fun `the statement points at its own Medication, and one with no nutrients names its medication in place, as before`() {
        val pointing = ManualFhirWriter.resource(tablet, "d3", today)
        val plain = ManualFhirWriter.resource(tablet.copy(nutrients = emptyMap()), "d3", today, base = pointing)

        assertThat(pointing.obj("medicationReference").toString()).isEqualTo("""{"reference":"Medication/d3","display":"Vitamin D3"}""")
        assertThat(pointing.containsKey("medicationCodeableConcept")).isFalse()
        assertThat(ManualMedicationIngredients.ownMedicationId(pointing)).isEqualTo("d3")
        assertThat(plain.containsKey("medicationReference")).isFalse()
        assertThat(plain.obj("medicationCodeableConcept")?.string("text")).isEqualTo("Vitamin D3")
        assertThat(ManualMedicationIngredients.ownMedicationId(plain)).isNull()
        assertThat(ManualFhirWriter.medication(tablet.copy(nutrients = emptyMap()), "d3")).isNull()
    }

    @Test
    fun `a prescription points at its Medication the same way`() {
        val prescription = tablet.copy(kind = ManualRecordKind.PRESCRIPTION, status = "active")

        val written = ManualFhirWriter.resource(prescription, "rx", today)

        assertThat(written.obj("medicationReference")?.string("reference")).isEqualTo("Medication/rx")
        assertThat(ManualFhirWriter.medication(prescription, "rx")?.objects("ingredient")).hasSize(3)
    }

    @Test
    fun `a record read back with its Medication takes its name, code and nutrients from there`() {
        val draft = ManualFhirWriter.draftOf(
            ManualRecordKind.MEDICATION,
            ManualFhirWriter.resource(tablet, "d3", today),
            medication = ManualFhirWriter.medication(tablet, "d3"),
        )

        assertThat(draft.name).isEqualTo("Vitamin D3")
        assertThat(draft.code).isEqualTo(ManualCode("http://www.whocc.no/atc", "A11CC05"))
        assertThat(draft.nutrients).isEqualTo(tablet.nutrients)
    }

    @Test
    fun `an ingredient in another code system, in a unit that does not fit, or with no amount is not taken for a nutrient`() {
        val medication = json(
            """
            {"resourceType":"Medication","id":"m","ingredient":[
              {"itemCodeableConcept":{"coding":[{"system":"http://snomed.info/sct","code":"18414002"}]},
               "strength":{"numerator":{"value":25,"code":"ug"},"denominator":{"value":1}}},
              {"itemCodeableConcept":{"coding":[{"system":"${ManualMedicationIngredients.NutrientSystem}","code":"VITAMIN_D"}]},
               "strength":{"numerator":{"value":4,"code":"kcal"}}},
              {"itemCodeableConcept":{"coding":[{"system":"${ManualMedicationIngredients.NutrientSystem}","code":"IRON"}]},
               "strength":{"numerator":{"code":"mg"}}},
              {"itemCodeableConcept":{"coding":[{"system":"${ManualMedicationIngredients.NutrientSystem}","code":"MAGNESIUM"}]},
               "strength":{"numerator":{"value":750,"code":"mg"},"denominator":{"value":2}}}
            ]}
            """.trimIndent(),
        )

        assertThat(ManualMedicationIngredients.nutrientsOf(medication)).containsExactly(NutritionNutrient.MAGNESIUM, 0.375)
    }

    @Test
    fun `only a Medication with the record's own id is the record's own`() {
        val shared = json("""{"resourceType":"MedicationStatement","id":"s1","medicationReference":{"reference":"Medication/pharmacy-42"}}""")

        assertThat(ManualMedicationIngredients.ownMedicationId(shared)).isNull()
    }
}
