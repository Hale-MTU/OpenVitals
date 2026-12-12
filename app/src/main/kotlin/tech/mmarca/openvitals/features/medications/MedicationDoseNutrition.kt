package tech.mmarca.openvitals.features.medications

import android.util.Log
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.data.repository.contract.NutritionRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.medicationNutritionClientRecordId
import tech.mmarca.openvitals.domain.medication.nutritionOf

/**
 * What a taken dose adds to nutrition, kept in Health Connect as one nutrition record per dose,
 * like a logged food, so the Nutrition screen, the report and other apps count it. A dose taken
 * writes its record; one taken back or skipped removes it. Editing a medication's nutrients
 * rewrites nothing, and deleting the medication leaves what its doses wrote: they are history,
 * as a food's logged portions are.
 */
interface MedicationDoseNutrition {
    /** After [dose] was logged on this phone. It never throws: the dose stands whatever Health Connect says. */
    suspend fun logged(dose: DoseLog)
}

/** Nothing reaches nutrition, as in a test of a screen that is not about it. */
object NoMedicationDoseNutrition : MedicationDoseNutrition {
    override suspend fun logged(dose: DoseLog) = Unit
}

/**
 * A medication that holds no nutrients makes no call, and neither does one OpenVitals may not
 * write nutrition for. A dose logged from another phone writes nothing here: the record that
 * phone wrote comes over with its Health Connect records.
 */
@Singleton
class HealthConnectMedicationDoseNutrition @Inject constructor(
    private val medications: MedicationRepository,
    private val nutrition: NutritionRepository,
) : MedicationDoseNutrition {

    override suspend fun logged(dose: DoseLog) {
        try {
            val medication = medications.plan(dose.medicationId)?.medication ?: return
            if (medication.nutrients.isEmpty() || !nutrition.hasNutritionWritePermission()) return
            val request = medication.nutritionOf(dose)
            if (request != null) {
                nutrition.writeNutritionEntry(request)
            } else {
                nutrition.deleteNutritionEntriesByClientRecordId(listOf(medicationNutritionClientRecordId(medication.id, dose.slot)))
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            // The throwable says what went wrong. No dose, nutrient or name is logged.
            Log.w(TAG, "A dose's nutrition record was not written", failure)
        }
    }

    private companion object {
        const val TAG = "MedicationNutrition"
    }
}
