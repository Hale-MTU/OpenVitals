package tech.mmarca.openvitals.domain.medication

import java.time.Instant
import java.time.LocalDate
import tech.mmarca.openvitals.domain.model.NutritionNutrient

/** The shape a medication comes in. It names the icon and the unit a dose is counted in; nothing is computed from it. */
enum class MedicationForm {
    TABLET, CAPSULE, LIQUID, DROPS, INHALER, INJECTION, PATCH, CREAM, GEL, OINTMENT, LOTION, SPRAY, POWDER, SUPPOSITORY, FOAM, DEVICE, OTHER,
}

/** How much active ingredient one unit holds, as the box prints it: 500 mg. */
data class MedicationStrength(val value: Double, val unit: String)

/** A code a register or a medical record gave the medication. [system] is a code system URI, or null when unknown. */
data class MedicationCoding(val system: String?, val code: String, val display: String? = null)

/**
 * The medical record a medication was tracked from. [sourceUri] is the source's FHIR base, which
 * is the same on every phone; Health Connect's own source id is not.
 */
data class MedicationOrigin(val sourceUri: String, val resourceType: String, val resourceId: String)

/**
 * A medication the user tracks. Health Connect cannot hold its schedule or a log of its doses, so
 * it lives in the app. [startDate] and [endDate] are when the person takes it; no dose is due
 * outside them. [color] names the colour that tells it from the others in a list or a chart; null
 * leaves the choice to the screen. [nutrients] is what one unit holds, as a vitamin tablet's label
 * says: grams, or kcal for energy, by nutrient. A dose taken adds them to nutrition, times its
 * units; see [nutritionOf]. [supply] is how much of it is at home, or null when nobody keeps count. [updatedAt] is the last edit: across phones the newer one wins. A deleted
 * medication stays as a mark, with [deletedAt] set, so a sync does not bring it back.
 */
data class Medication(
    val id: String,
    val name: String,
    val startDate: LocalDate,
    val createdAt: Instant,
    val updatedAt: Instant,
    val nickname: String? = null,
    val form: MedicationForm = MedicationForm.TABLET,
    val strength: MedicationStrength? = null,
    val activeIngredient: String? = null,
    val codings: List<MedicationCoding> = emptyList(),
    val note: String = "",
    val color: String? = null,
    val endDate: LocalDate? = null,
    val archivedAt: Instant? = null,
    val origin: MedicationOrigin? = null,
    val deletedAt: Instant? = null,
    val nutrients: Map<NutritionNutrient, Double> = emptyMap(),
    val supply: MedicationSupply? = null,
) {
    /** The name the user gave it, else its own. */
    val displayName: String get() = nickname?.takeIf { it.isNotBlank() } ?: name

    val isArchived: Boolean get() = archivedAt != null

    val isDeleted: Boolean get() = deletedAt != null

    /** Whether [date] lies between the first and the last day it is taken, both included. */
    fun covers(date: LocalDate): Boolean = !date.isBefore(startDate) && (endDate == null || !date.isAfter(endDate))
}
