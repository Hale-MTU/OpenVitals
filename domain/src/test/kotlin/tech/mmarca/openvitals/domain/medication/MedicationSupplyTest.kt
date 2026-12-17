package tech.mmarca.openvitals.domain.medication

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.at
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.day
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.medication
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.moment
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.plan

/** What is left at home follows the dose log: nothing else counts it down, and nothing has to count it back up. */
class MedicationSupplyTest {
    private val counted = Instant.parse("2026-03-10T09:00:00Z")
    private val supply = MedicationSupply(count = 10.0, countedAt = counted, remindAt = 3.0)

    private fun dose(hoursAfter: Long, quantity: Double? = 1.0, status: DoseStatus = DoseStatus.TAKEN, id: String = "med-1") = DoseLog(
        medicationId = id,
        slot = "x-$hoursAfter",
        date = day("2026-03-10"),
        status = status,
        updatedAt = counted,
        quantity = quantity,
        takenAt = counted.plusSeconds(hoursAfter * 3_600).takeIf { status == DoseStatus.TAKEN },
    )

    @Test
    fun `doses taken since the count come off, and those taken before it, skipped or taken back do not`() {
        val doses = listOf(dose(1), dose(2, 2.0), dose(-1), dose(0), dose(3, status = DoseStatus.SKIPPED), dose(4, status = DoseStatus.CLEARED))

        assertThat(supply.left(doses)).isEqualTo(SupplyLeft(7.0, isLow = false))
    }

    @Test
    fun `it is low at the number asked for, never below nothing, and never low when no number was given`() {
        assertThat(supply.left(listOf(dose(1, 7.0)))).isEqualTo(SupplyLeft(3.0, isLow = true))
        assertThat(supply.left(listOf(dose(1, 12.0)))).isEqualTo(SupplyLeft(0.0, isLow = true))
        assertThat(supply.copy(remindAt = null).left(listOf(dose(1, 12.0))).isLow).isFalse()
    }

    @Test
    fun `parts of a unit add up without a crumb left over`() {
        val doses = (1L..10L).map { dose(it, 0.1) }

        assertThat(supply.copy(count = 1.0).left(doses).units).isEqualTo(0.0)
    }

    @Test
    fun `a refill adds to what is left, and a dose logged late for before the refill still comes off`() {
        val refilled = supply.refilled(30.0, listOf(dose(1)))

        assertThat(refilled.left(listOf(dose(1))).units).isEqualTo(39.0)
        assertThat(refilled.left(listOf(dose(1), dose(2))).units).isEqualTo(38.0)
    }

    @Test
    fun `a refill after more doses than were counted starts from nothing left`() {
        val doses = listOf(dose(1, 14.0))

        assertThat(supply.refilled(30.0, doses).left(doses).units).isEqualTo(30.0)
    }

    @Test
    fun `only medications with a supply are counted, each by its own doses`() {
        val counted = plan(medication = medication().copy(supply = supply))
        val uncounted = plan(medication = medication("med-2"))

        assertThat(suppliesLeft(listOf(counted, uncounted), listOf(dose(1), dose(1, id = "med-2")))).containsExactly("med-1", SupplyLeft(9.0, isLow = false))
    }

    @Test
    fun `it lasts until the day of the last dose it covers, from the next one on`() {
        val twiceADay = plan(ScheduleRule.Daily, at("08:00"), at("20:00", quantity = 2.0))
        val now = moment("2026-03-10T12:00")

        // 20:00 today takes two, and tomorrow three.
        assertThat(twiceADay.supplyLastsUntil(5.0, now)).isEqualTo(day("2026-03-11"))
        assertThat(twiceADay.supplyLastsUntil(4.0, now)).isEqualTo(day("2026-03-11"))
        assertThat(twiceADay.supplyLastsUntil(2.0, now)).isEqualTo(day("2026-03-10"))
        assertThat(twiceADay.supplyLastsUntil(1.0, now)).isNull()
    }

    @Test
    fun `no day is given where the schedule gives none, or the course ends first`() {
        val now = moment("2026-03-10T12:00")

        assertThat(plan(ScheduleRule.AsNeeded, times = emptyArray()).supplyLastsUntil(5.0, now)).isNull()
        assertThat(plan(medication = medication(end = day("2026-03-12"))).supplyLastsUntil(50.0, now)).isNull()
        assertThat(plan(medication = medication().copy(archivedAt = counted)).supplyLastsUntil(5.0, now)).isNull()
    }
}
