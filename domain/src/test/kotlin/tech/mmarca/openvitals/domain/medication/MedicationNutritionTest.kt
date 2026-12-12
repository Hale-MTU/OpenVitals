package tech.mmarca.openvitals.domain.medication

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.day
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.medication
import tech.mmarca.openvitals.domain.model.NutritionNutrient

/** What a dose adds to nutrition: what one unit holds, times the units taken, under one id per dose. */
class MedicationNutritionTest {

    private val takenAt = Instant.parse("2026-03-10T07:05:00Z")
    private val edited = Instant.parse("2026-03-10T07:06:00Z")
    private val vitaminD = medication("d3").copy(
        name = "Vitamin D3",
        nutrients = mapOf(NutritionNutrient.VITAMIN_D to 0.000025, NutritionNutrient.CALCIUM to 0.1),
    )

    private fun dose(status: DoseStatus = DoseStatus.TAKEN, quantity: Double? = 2.0, takenAt: Instant? = this.takenAt) =
        DoseLog("d3", "2026-03-10T08:00", day("2026-03-10"), status, updatedAt = edited, quantity = quantity, takenAt = takenAt)

    @Test
    fun `a taken dose writes what its units hold, when it was taken, under the name the user knows it by`() {
        val request = vitaminD.copy(nickname = "Sunshine").nutritionOf(dose())!!

        assertThat(request.nutrientValues[NutritionNutrient.VITAMIN_D]).isWithin(1e-12).of(0.00005)
        assertThat(request.nutrientValues[NutritionNutrient.CALCIUM]).isWithin(1e-12).of(0.2)
        assertThat(request.time).isEqualTo(takenAt)
        assertThat(request.name).isEqualTo("Sunshine")
        assertThat(request.clientRecordId).isEqualTo("openvitals_medication_d3_2026-03-10T08:00")
        assertThat(request.clientRecordVersion).isEqualTo(edited.toEpochMilli())
    }

    @Test
    fun `a dose with no amount is one unit`() {
        assertThat(vitaminD.nutritionOf(dose(quantity = null))?.nutrientValues).isEqualTo(vitaminD.nutrients)
    }

    @Test
    fun `nothing is written for a dose not taken, one with no time, or a medication that holds nothing`() {
        val nothing = listOf(
            vitaminD.nutritionOf(dose(DoseStatus.SKIPPED)),
            vitaminD.nutritionOf(dose(DoseStatus.CLEARED)),
            vitaminD.nutritionOf(dose(takenAt = null)),
            vitaminD.nutritionOf(dose(quantity = 0.0)),
            vitaminD.copy(nutrients = emptyMap()).nutritionOf(dose()),
        )

        assertThat(nothing).containsExactly(null, null, null, null, null)
    }

    @Test
    fun `a nutrient past what Health Connect takes is left out, and the rest is written`() {
        val bulk = vitaminD.copy(nutrients = mapOf(NutritionNutrient.PROTEIN to 6000.0, NutritionNutrient.VITAMIN_D to 0.000025))

        assertThat(bulk.nutritionOf(dose())?.nutrientValues?.keys).containsExactly(NutritionNutrient.VITAMIN_D)
    }
}
