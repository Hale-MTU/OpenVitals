package tech.mmarca.openvitals.domain.medical

import java.math.BigDecimal
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import tech.mmarca.openvitals.domain.model.NutrientLabelUnit
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.model.NutritionNutrientUnit
import tech.mmarca.openvitals.domain.model.labelUnit

/**
 * What one unit of a medication holds, in FHIR: the ingredients of a Medication record, each a
 * nutrient with its strength per unit, such as 25 µg of vitamin D in one tablet.
 *
 * Health Connect refuses a resource contained in another, so the Medication is a record of its
 * own. It has the id of the statement or prescription that points at it through
 * `medicationReference`, which is how this app tells its own from a Medication another record
 * shares. A nutrient is coded in [NutrientSystem], so it reads back exactly. An ingredient coded
 * any other way, such as a pharmacy's drug substance, is not taken for a nutrient: it names what
 * the drug is, not what a label counts.
 */
object ManualMedicationIngredients {
    const val NutrientSystem = "https://hale.ngo/fhir/CodeSystem/openvitals-nutrient"
    const val ResourceType = "Medication"

    /**
     * The Medication record that holds [nutrients], with [id] and [code], or null when there are
     * none. [base] is the stored record: fields this app does not write stay in it.
     */
    fun medication(
        id: String,
        code: JsonObject,
        nutrients: Map<NutritionNutrient, Double>,
        base: JsonObject? = null,
        savedAt: Instant? = null,
    ): JsonObject? {
        if (nutrients.isEmpty()) return null
        val start = (base ?: JsonObject(emptyMap())).without("resourceType", "id", "code", "ingredient")
        val fields = LinkedHashMap<String, JsonElement>()
        fields["resourceType"] = JsonPrimitive(ResourceType)
        fields["id"] = JsonPrimitive(id)
        val meta = (start.obj("meta") ?: JsonObject(emptyMap())).with("source", JsonPrimitive(ManualFhirWriter.SourceBaseUri))
        fields["meta"] = savedAt?.let { meta.with("lastUpdated", JsonPrimitive(it.truncatedTo(ChronoUnit.SECONDS).toString())) } ?: meta
        start.forEach { (key, value) -> if (key !in fields) fields[key] = value }
        fields["code"] = code
        fields["ingredient"] = buildJsonArray {
            nutrients.entries.sortedBy { it.key.ordinal }.forEach { (nutrient, value) -> add(ingredient(nutrient, value)) }
        }
        return JsonObject(fields)
    }

    /** How a statement or a prescription with [id] points at its Medication, with the medication's [name]. */
    fun reference(id: String, name: String): JsonObject = buildJsonObject {
        put("reference", "$ResourceType/$id")
        put("display", name)
    }

    /** The id of the Medication [record] points at when it is the record's own, the one with its id. Null for any other. */
    fun ownMedicationId(record: JsonObject): String? {
        val id = record.string("id") ?: return null
        return id.takeIf { record.obj("medicationReference")?.string("reference") == "$ResourceType/$id" }
    }

    /**
     * What one unit holds, in grams or kcal, read from [medication]'s ingredients. One in another
     * code system, with a unit this app does not write, or with no amount is left out.
     */
    fun nutrientsOf(medication: JsonObject): Map<NutritionNutrient, Double> =
        medication.objects("ingredient").mapNotNull { ingredient ->
            val code = ingredient.obj("itemCodeableConcept")?.objects("coding")
                ?.firstOrNull { it.string("system") == NutrientSystem }?.string("code")
            val nutrient = NutritionNutrient.entries.firstOrNull { it.name == code } ?: return@mapNotNull null
            val strength = ingredient.obj("strength") ?: return@mapNotNull null
            val numerator = strength.obj("numerator") ?: return@mapNotNull null
            val unit = LabelUnits.entries.firstOrNull { it.value == numerator.string("code") }?.key ?: return@mapNotNull null
            if ((unit == NutrientLabelUnit.KCAL) != (nutrient.unit == NutritionNutrientUnit.ENERGY_KCAL)) return@mapNotNull null
            val amount = numerator.decimal("value") ?: return@mapNotNull null
            val per = strength.obj("denominator")?.decimal("value") ?: BigDecimal.ONE
            if (per.signum() <= 0) return@mapNotNull null
            val stored = amount.movePointLeft(unit.decimalShift).divide(per, java.math.MathContext.DECIMAL64).toDouble()
            stored.takeIf { it > 0.0 && it.isFinite() }?.let { nutrient to it }
        }.toMap()

    /** A nutrient with its amount in one unit, in the unit a label prints it in, and per one unit. */
    private fun ingredient(nutrient: NutritionNutrient, value: Double): JsonObject = buildJsonObject {
        val name = nutrient.englishName()
        put(
            "itemCodeableConcept",
            buildJsonObject {
                put(
                    "coding",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("system", NutrientSystem)
                                put("code", nutrient.name)
                                put("display", name)
                            },
                        )
                    },
                )
                put("text", name)
            },
        )
        val unit = nutrient.labelUnit
        put(
            "strength",
            buildJsonObject {
                put(
                    "numerator",
                    buildJsonObject {
                        put("value", JsonPrimitive(BigDecimal.valueOf(value).movePointRight(unit.decimalShift).plain()))
                        put("unit", unit.symbol)
                        put("system", UcumSystem)
                        put("code", LabelUnits.getValue(unit))
                    },
                )
                put("denominator", buildJsonObject { put("value", 1) })
            },
        )
    }

    /** "Vitamin B12", "Total carbohydrate": the display beside the code, and the text a reader without the code system shows. */
    private fun NutritionNutrient.englishName(): String {
        val words = name.lowercase().split('_')
        return if (words.first() == "vitamin") {
            "Vitamin " + words.drop(1).joinToString(" ") { it.uppercase() }
        } else {
            words.joinToString(" ").replaceFirstChar { it.uppercase() }
        }
    }

    /** 500, not 5E+2: a JSON number in plain digits, without trailing zeros. */
    private fun BigDecimal.plain(): BigDecimal = stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }

    private fun JsonObject.decimal(key: String): BigDecimal? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBigDecimalOrNull()

    /** The UCUM code of each unit a label prints. */
    private val LabelUnits = mapOf(
        NutrientLabelUnit.KCAL to "kcal",
        NutrientLabelUnit.GRAM to "g",
        NutrientLabelUnit.MILLIGRAM to "mg",
        NutrientLabelUnit.MICROGRAM to "ug",
    )

    private const val UcumSystem = "http://unitsofmeasure.org"
}
