package tech.mmarca.openvitals.features.medications

import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.MedicationForm

/** The days a dose beside the schedule may be logged on: a forgotten one goes to its own day (#490). */
class MedicationDoseDayTest {

    private val today = LocalDate.of(2026, 3, 10)

    private fun row(firstDay: LocalDate? = null, lastDay: LocalDate? = null) = AsNeededRow(
        medicationId = "met",
        name = "Metformin",
        form = MedicationForm.TABLET,
        strength = null,
        offeredQuantity = 1.0,
        firstDay = firstDay,
        lastDay = lastDay,
    )

    @Test
    fun `a dose opens on the day shown and may go back to the medication's first day, never past today`() {
        val day = asNeededDoseDay(row(firstDay = LocalDate.of(2026, 3, 1)), day = today.minusDays(1), today = today)

        assertThat(day).isEqualTo(DoseDay(today.minusDays(1), movable = true, earliest = LocalDate.of(2026, 3, 1), latest = today))
    }

    @Test
    fun `a medication that ended stops at its last day, and the day shown is brought inside its days`() {
        val ended = row(firstDay = LocalDate.of(2026, 3, 1), lastDay = LocalDate.of(2026, 3, 5))

        assertThat(asNeededDoseDay(ended, day = today, today = today).let { it.date to it.latest })
            .isEqualTo(LocalDate.of(2026, 3, 5) to LocalDate.of(2026, 3, 5))
        assertThat(asNeededDoseDay(ended, day = LocalDate.of(2026, 2, 20), today = today).date).isEqualTo(LocalDate.of(2026, 3, 1))
    }

    @Test
    fun `a medication that starts tomorrow offers only today`() {
        val day = asNeededDoseDay(row(firstDay = today.plusDays(1)), day = today, today = today)

        assertThat(listOf(day.earliest, day.date, day.latest)).containsExactly(today, today, today)
    }
}
