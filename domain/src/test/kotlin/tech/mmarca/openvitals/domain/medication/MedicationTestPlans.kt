package tech.mmarca.openvitals.domain.medication

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Shared pieces for the medication tests: a medication, a plan, and times written as hours and minutes. */
internal object MedicationTestPlans {
    val Created: Instant = Instant.parse("2026-03-01T09:00:00Z")
    val Start: LocalDate = LocalDate.of(2026, 3, 1)

    fun medication(id: String = "med-1", start: LocalDate = Start, end: LocalDate? = null): Medication =
        Medication(id = id, name = "Metformin", startDate = start, createdAt = Created, updatedAt = Created, endDate = end)

    fun at(time: String, quantity: Double = 1.0): DoseTime = DoseTime(LocalTime.parse(time), quantity)

    fun day(text: String): LocalDate = LocalDate.parse(text)

    fun moment(text: String): LocalDateTime = LocalDateTime.parse(text)

    /** A plan whose one schedule has stood since the start of its first day. */
    fun plan(
        rule: ScheduleRule = ScheduleRule.Daily,
        vararg times: DoseTime = arrayOf(at("08:00"), at("20:00")),
        medication: Medication = medication(),
    ): MedicationPlan = MedicationPlan(medication, listOf(ScheduleVersion(medication.startDate.atStartOfDay(), rule, times.toList())))

    fun MedicationPlan.slotsOn(from: String, to: String = from): List<String> = occurrences(day(from), day(to)).map { it.slot.key }
}
