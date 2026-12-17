package tech.mmarca.openvitals.domain.medication

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.round

/**
 * How much of a medication is at home, in the units a dose is counted in. Only a count is stored:
 * [count] units as of [countedAt]. What is left now is worked out from the doses logged since, so
 * a dose taken back puts its units back, and two phones with the same dose log agree. At
 * [remindAt] units or fewer it is running low; null never says so.
 */
data class MedicationSupply(val count: Double, val countedAt: Instant, val remindAt: Double? = null)

/** What is left of a medication now, and whether that is little enough to say so. */
data class SupplyLeft(val units: Double, val isLow: Boolean)

/** What is left once [doses], all of this medication, are taken off. A dose taken before the count was already out of it. */
fun MedicationSupply.left(doses: List<DoseLog>): SupplyLeft {
    // To a thousandth: ten doses of 0.1 leave nothing, not a crumb of binary arithmetic.
    val units = (round((count - usedBy(doses)) * 1_000) / 1_000).coerceAtLeast(0.0)
    return SupplyLeft(units, isLow = remindAt != null && units <= remindAt)
}

/**
 * The supply with [amount] more units. The moment it was counted stays, so a dose logged late, for
 * a time before the refill, still comes off. Doses logged beyond what the count held are written off.
 */
fun MedicationSupply.refilled(amount: Double, doses: List<DoseLog>): MedicationSupply = copy(count = maxOf(count, usedBy(doses)) + amount)

private fun MedicationSupply.usedBy(doses: List<DoseLog>): Double =
    doses.filter { it.status == DoseStatus.TAKEN && it.takenAt?.isAfter(countedAt) == true }.sumOf { it.quantity ?: 0.0 }

/** What is left of each of [plans] that has a supply, by medication. [doses] may hold those of any medication. */
fun suppliesLeft(plans: List<MedicationPlan>, doses: List<DoseLog>): Map<String, SupplyLeft> {
    val byMedication = doses.groupBy { it.medicationId }
    return plans.mapNotNull { plan -> plan.medication.supply?.let { plan.medication.id to it.left(byMedication[plan.medication.id].orEmpty()) } }.toMap()
}

/**
 * The day of the last dose [units] cover, taking every dose due after [now]. Null when they do not
 * cover the next one, when nothing is due, and when they outlast a year or the course itself.
 */
fun MedicationPlan.supplyLastsUntil(units: Double, now: LocalDateTime): LocalDate? {
    if (medication.isArchived) return null
    var left = units
    var last: LocalDate? = null
    occurrences(now.toLocalDate(), now.toLocalDate().plusDays(LookAheadDays)).filter { it.slot.at.isAfter(now) }.forEach { dose ->
        left -= dose.quantity
        // The same thousandth as above, so ten doses of 0.1 cover ten doses.
        if (left < -0.0005) return last
        last = dose.slot.date
    }
    return null
}

private const val LookAheadDays = 365L
