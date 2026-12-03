package tech.mmarca.openvitals.domain.medical

import java.time.LocalTime
import kotlinx.serialization.json.JsonObject

/**
 * Reads a FHIR `Dosage` into what a form holds. Nothing is made up: a frequency with no times of
 * day reads back with none, and a dose given as a range reads back with no amount. A period with
 * no frequency reads as once in it, which is what FHIR takes a missing frequency to mean.
 */
internal object FhirDosageReader {
    fun dosageOf(dosage: JsonObject?): ManualDosage {
        if (dosage == null) return ManualDosage()
        val repeat = dosage.obj("timing")?.obj("repeat")
        val quantity = dosage.objects("doseAndRate").firstOrNull()?.obj("doseQuantity")
        val period = repeat?.primitive("period")?.content
        val frequency = repeat?.primitive("frequency")?.content?.toIntOrNull() ?: 1.takeIf { period != null }
        return ManualDosage(
            dose = quantity?.primitive("value")?.content.orEmpty(),
            doseUnit = (quantity?.string("unit") ?: quantity?.string("code")).orEmpty(),
            frequency = frequency?.toString().orEmpty(),
            period = period ?: "1",
            periodUnit = repeat?.string("periodUnit") ?: DosagePeriodUnits.first(),
            daysOfWeek = repeat?.strings("dayOfWeek").orEmpty(),
            timesOfDay = repeat?.strings("timeOfDay").orEmpty().mapNotNull { runCatching { LocalTime.parse(it) }.getOrNull() },
            asNeeded = dosage.primitive("asNeededBoolean")?.content == "true" || dosage.obj("asNeededCodeableConcept") != null,
            route = dosage.obj("route")?.codeableLabel().orEmpty(),
        )
    }
}
