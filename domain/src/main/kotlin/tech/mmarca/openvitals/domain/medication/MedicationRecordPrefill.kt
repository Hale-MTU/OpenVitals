package tech.mmarca.openvitals.domain.medication

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import tech.mmarca.openvitals.domain.medical.ManualRecordDraft
import tech.mmarca.openvitals.domain.model.NutritionNutrient

/**
 * What a medical record says of a medication, for the editor to start from when the user tracks
 * it. Only what the record states is taken: [days], [everyDays] and [times] are empty or null
 * where it gives none, and the editor then shows what it shows for a new medication, for the user
 * to set. Nothing here is saved until the user saves the form.
 */
data class MedicationRecordPrefill(
    val name: String,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val note: String = "",
    val strength: MedicationStrength? = null,
    val coding: MedicationCoding? = null,
    val asNeeded: Boolean = false,
    val days: Set<DayOfWeek> = emptySet(),
    /** Taken every this many days, when the record says a period of two days or more, or of whole weeks. */
    val everyDays: Int? = null,
    val times: List<LocalTime> = emptyList(),
    /** What one unit holds, from the ingredients of the record's own Medication. */
    val nutrients: Map<NutritionNutrient, Double> = emptyMap(),
)

/**
 * The record read for tracking. The dosage as the record words it goes into the note, under the
 * record's own note: once the medication is tracked, the record's dosage line says the tracker's
 * schedule, and what a person typed there should not be lost with it. A dose with a plain unit is
 * offered as the strength of one unit.
 */
fun ManualRecordDraft.trackingPrefill(): MedicationRecordPrefill {
    val amount = dosage.dose.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 }
    val unit = dosage.doseUnit.trim()
    val period = dosage.period.trim().toIntOrNull()
    val once = dosage.frequency.trim().toIntOrNull() == 1
    return MedicationRecordPrefill(
        name = name.trim(),
        startDate = date,
        endDate = endDate,
        note = listOf(note.trim(), detail.trim()).filter { it.isNotEmpty() }.joinToString("\n"),
        strength = amount?.takeIf { unit.isNotEmpty() && unit.none { it == '/' || it == '%' } }?.let { MedicationStrength(it, unit) },
        coding = code?.takeIf { it.code.isNotBlank() }?.let { MedicationCoding(it.system, it.code.trim()) },
        asNeeded = dosage.asNeeded,
        days = dosage.daysOfWeek.mapNotNull { code -> DayOfWeek.entries.firstOrNull { it.name.take(3).equals(code, ignoreCase = true) } }.toSet(),
        everyDays = when {
            !once || period == null -> null
            dosage.periodUnit == "d" -> period
            dosage.periodUnit == "wk" -> period * 7
            else -> null
        }?.takeIf { it in ScheduleRule.IntervalRange },
        times = dosage.timesOfDay.map { it.withSecond(0).withNano(0) }.distinct().sorted(),
        nutrients = nutrients,
    )
}
