package tech.mmarca.openvitals.domain.medication

import tech.mmarca.openvitals.domain.model.NutritionWriteRequest

/**
 * The client-record-id prefix of the nutrition record a taken dose writes. The beverage screens
 * skip it, so a vitamin tablet never shows up as a drink. It must not start with
 * `openvitals_nutrition_`, which they read as one.
 */
const val OpenVitalsMedicationNutritionClientRecordPrefix = "openvitals_medication_"

/** Health Connect refuses a larger value per nutrient. */
private const val MaxNutrientValue = 10000.0

/**
 * The client id of the nutrition record of dose [slot] of medication [medicationId]. It is the
 * same every time, so a dose logged again replaces its record and one taken back finds it.
 */
fun medicationNutritionClientRecordId(medicationId: String, slot: String): String =
    "$OpenVitalsMedicationNutritionClientRecordPrefix${medicationId}_$slot"

/**
 * What [dose] adds to nutrition: the nutrients of one unit times the units taken, at the moment
 * it was taken, under the medication's name. Null when it adds nothing: the medication holds no
 * nutrients, the dose was not taken, or it has no time. A dose with no amount is one unit. A
 * nutrient that would come to more than Health Connect takes is left out, and the rest written.
 *
 * The record's version is the dose's last edit, so a later edit of the dose replaces it and an
 * earlier one never does.
 */
fun Medication.nutritionOf(dose: DoseLog): NutritionWriteRequest? {
    if (dose.status != DoseStatus.TAKEN || nutrients.isEmpty()) return null
    val takenAt = dose.takenAt ?: return null
    val units = dose.quantity ?: 1.0
    if (!(units > 0.0) || !units.isFinite()) return null
    val values = nutrients
        .mapValues { (_, perUnit) -> perUnit * units }
        .filterValues { it > 0.0 && it.isFinite() && it <= MaxNutrientValue }
    if (values.isEmpty()) return null
    return NutritionWriteRequest(
        time = takenAt,
        nutrientValues = values,
        name = displayName,
        clientRecordId = medicationNutritionClientRecordId(id, dose.slot),
        clientRecordVersion = dose.updatedAt.toEpochMilli(),
    )
}
