package tech.mmarca.openvitals.domain.medication

import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import tech.mmarca.openvitals.domain.medical.ManualCode
import tech.mmarca.openvitals.domain.medical.ManualDosage
import tech.mmarca.openvitals.domain.medical.ManualRecordDraft
import tech.mmarca.openvitals.domain.medical.ManualRecordKind

/**
 * A tracked medication as the medical record that mirrors it, a FHIR `MedicationStatement`.
 *
 * The tracker owns the name, the status, the two ends of the period, the note, the dosage in
 * words ([scheduleWords], which the caller writes in the user's language), how often it is
 * taken and how much, and what one unit holds, which the record keeps as its Medication's
 * ingredients. Everything else [stored] holds stays: the reason, the route, a code the user
 * typed.
 *
 * FHIR's timing has no way to say "21 days on, 7 off", so a cycle is said in words alone. A dose
 * is written as an amount only when it can be one: for a tablet, a capsule or a suppository with
 * a plain strength, the units taken times what one holds.
 */
fun MedicationPlan.recordDraft(
    today: LocalDate,
    zone: ZoneId,
    scheduleWords: String,
    stored: ManualRecordDraft? = null,
): ManualRecordDraft {
    val base = stored ?: ManualRecordDraft(ManualRecordKind.MEDICATION)
    val archivedOn = medication.archivedAt?.atZone(zone)?.toLocalDate()
    val lastDay = listOfNotNull(archivedOn, medication.endDate).minOrNull()
    // The schedule in force, or the one an archived medication last had.
    val version = current ?: versions.maxByOrNull { it.effectiveFrom }
    return base.copy(
        name = medication.name,
        status = status(today, archivedOn),
        date = medication.startDate,
        // Archived before its first day: it has no period to end.
        endDate = lastDay?.takeUnless { it.isBefore(medication.startDate) },
        detail = scheduleWords,
        code = base.code ?: medication.codings.firstOrNull { it.system != null }?.let { ManualCode(it.system, it.code) },
        note = medication.note,
        dosage = version.dosage(medication, base.dosage),
        nutrients = medication.nutrients,
    )
}

/**
 * FHIR's status for the statement: still ahead, being taken, over, or given up before the day it
 * was meant to end.
 */
private fun MedicationPlan.status(today: LocalDate, archivedOn: LocalDate?): String {
    val end = medication.endDate
    return when {
        archivedOn != null -> if ((end != null && archivedOn.isBefore(end)) || archivedOn.isBefore(medication.startDate)) "stopped" else "completed"
        end != null && today.isAfter(end) -> "completed"
        medication.startDate.isAfter(today) -> "intended"
        else -> "active"
    }
}

private fun ScheduleVersion?.dosage(medication: Medication, stored: ManualDosage): ManualDosage {
    val rule = this?.rule
    val times = this?.times.orEmpty()
    // A cycle's days cannot be said in FHIR's timing, and times alone would read as every day.
    val timed = rule != null && rule != ScheduleRule.AsNeeded && rule !is ScheduleRule.Cyclic && times.isNotEmpty()
    val amount = amount(medication, if (rule == ScheduleRule.AsNeeded) listOfNotNull(this?.asNeededQuantity) else times.map { it.quantity })
    return stored.copy(
        dose = amount?.first.orEmpty(),
        doseUnit = amount?.second.orEmpty(),
        frequency = if (timed) times.size.toString() else "",
        period = if (timed && rule is ScheduleRule.EveryNDays) rule.interval.toString() else "1",
        periodUnit = "d",
        daysOfWeek = if (timed && rule is ScheduleRule.Weekdays) DayOfWeek.entries.filter { it in rule.days }.map { it.fhirCode } else emptyList(),
        timesOfDay = if (timed) times.map { it.time }.sorted() else emptyList(),
        asNeeded = rule == ScheduleRule.AsNeeded,
    )
}

/**
 * The amount of one dose and its unit, when every dose of the day is the same and the form is
 * one whose strength is what a single unit holds. Two tablets of 500 mg are 1000 mg.
 */
private fun amount(medication: Medication, quantities: List<Double>): Pair<String, String>? {
    val strength = medication.strength ?: return null
    val unit = strength.unit.trim()
    val quantity = quantities.distinct().singleOrNull() ?: return null
    if (medication.form !in CountedForms || unit.isEmpty() || unit.any { it == '/' || it == '%' }) return null
    if (!(quantity > 0.0) || !(strength.value > 0.0)) return null
    val total = BigDecimal.valueOf(quantity).multiply(BigDecimal.valueOf(strength.value)).stripTrailingZeros()
    return total.toPlainString() to unit
}

/** The forms a dose of which is a count of units, each holding the strength. */
private val CountedForms = setOf(MedicationForm.TABLET, MedicationForm.CAPSULE, MedicationForm.SUPPOSITORY)

private val DayOfWeek.fhirCode: String get() = name.take(3).lowercase()
