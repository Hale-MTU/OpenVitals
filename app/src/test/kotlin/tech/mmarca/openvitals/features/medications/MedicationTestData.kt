package tech.mmarca.openvitals.features.medications

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import tech.mmarca.openvitals.domain.medication.DoseTime
import tech.mmarca.openvitals.domain.medication.Medication
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.ScheduleVersion

/** A Tuesday morning in Madrid, and the plans the screen tests share. */
internal object MedicationTestData {
    val Zone: ZoneId = ZoneId.of("Europe/Madrid")
    val Now: ZonedDateTime = ZonedDateTime.of(2026, 3, 10, 10, 15, 20, 0, Zone)
    val Today: LocalDate = Now.toLocalDate()
    val Created: Instant = Instant.parse("2026-03-01T09:00:00Z")
    private val Start: LocalDate = LocalDate.of(2026, 3, 1)

    fun at(time: String, quantity: Double = 1.0) = DoseTime(LocalTime.parse(time), quantity)

    fun plan(
        id: String,
        name: String,
        rule: ScheduleRule = ScheduleRule.Daily,
        vararg times: DoseTime = arrayOf(at("08:00"), at("20:00")),
        asNeededQuantity: Double? = null,
    ): MedicationPlan = MedicationPlan(
        Medication(id = id, name = name, startDate = Start, createdAt = Created, updatedAt = Created),
        listOf(ScheduleVersion(LocalDateTime.of(Start, LocalTime.MIDNIGHT), rule, times.toList(), asNeededQuantity = asNeededQuantity)),
    )
}
