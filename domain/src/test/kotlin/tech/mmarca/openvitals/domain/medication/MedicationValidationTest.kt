package tech.mmarca.openvitals.domain.medication

import com.google.common.truth.Truth.assertThat
import java.time.DayOfWeek
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.Start
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.at

/** What the editor refuses, and why each would break a dose later. */
class MedicationValidationTest {

    @Test
    fun `a medication needs a name and ends no earlier than it starts`() {
        assertThat(medicationProblems("Metformin", Start, null)).isEmpty()
        assertThat(medicationProblems("Metformin", Start, Start)).isEmpty()
        assertThat(medicationProblems("  ", Start, Start.minusDays(1)))
            .containsExactly(MedicationProblem.NAME_MISSING, MedicationProblem.END_BEFORE_START)
    }

    @Test
    fun `a schedule with dose days needs a time, each once, each with an amount above zero`() {
        assertThat(scheduleProblems(ScheduleRule.Daily, listOf(at("08:00"), at("20:00", quantity = 0.5)))).isEmpty()
        assertThat(scheduleProblems(ScheduleRule.Daily, emptyList())).containsExactly(MedicationProblem.NO_TIMES)
        // Seconds are not part of a slot, so these two would be one dose.
        assertThat(scheduleProblems(ScheduleRule.Daily, listOf(at("08:00"), at("08:00:30")))).containsExactly(MedicationProblem.DUPLICATE_TIME)
        assertThat(scheduleProblems(ScheduleRule.Daily, listOf(at("08:00", quantity = 0.0)))).containsExactly(MedicationProblem.QUANTITY_NOT_POSITIVE)
        assertThat(scheduleProblems(ScheduleRule.Daily, listOf(at("08:00", quantity = Double.NaN)))).containsExactly(MedicationProblem.QUANTITY_NOT_POSITIVE)
    }

    @Test
    fun `days of the week need a day, an interval at least two days, and a cycle days on and off`() {
        val times = listOf(at("08:00"))

        assertThat(scheduleProblems(ScheduleRule.Weekdays(emptySet()), times)).containsExactly(MedicationProblem.NO_DAYS)
        assertThat(scheduleProblems(ScheduleRule.Weekdays(setOf(DayOfWeek.SUNDAY)), times)).isEmpty()
        assertThat(scheduleProblems(ScheduleRule.EveryNDays(1, Start), times)).containsExactly(MedicationProblem.INTERVAL_OUT_OF_RANGE)
        assertThat(scheduleProblems(ScheduleRule.EveryNDays(366, Start), times)).containsExactly(MedicationProblem.INTERVAL_OUT_OF_RANGE)
        assertThat(scheduleProblems(ScheduleRule.EveryNDays(2, Start), times)).isEmpty()
        assertThat(scheduleProblems(ScheduleRule.Cyclic(21, 0, Start), times)).containsExactly(MedicationProblem.CYCLE_OUT_OF_RANGE)
        assertThat(scheduleProblems(ScheduleRule.Cyclic(366, 7, Start), times)).containsExactly(MedicationProblem.CYCLE_OUT_OF_RANGE)
        assertThat(scheduleProblems(ScheduleRule.Cyclic(21, 7, Start), times)).isEmpty()
    }

    @Test
    fun `an as-needed schedule has no times, and the amount it offers is above zero when set`() {
        assertThat(scheduleProblems(ScheduleRule.AsNeeded, emptyList())).isEmpty()
        assertThat(scheduleProblems(ScheduleRule.AsNeeded, emptyList(), asNeededQuantity = 2.0)).isEmpty()
        assertThat(scheduleProblems(ScheduleRule.AsNeeded, emptyList(), asNeededQuantity = -1.0)).containsExactly(MedicationProblem.QUANTITY_NOT_POSITIVE)
    }

    @Test
    fun `what is left can be nothing but not less, and the number to warn at can be left out`() {
        assertThat(supplyProblems(left = 0.0, remindAt = null)).isEmpty()
        assertThat(supplyProblems(left = 28.0, remindAt = 7.0)).isEmpty()
        assertThat(supplyProblems(left = -1.0, remindAt = 7.0)).containsExactly(MedicationProblem.SUPPLY_AMOUNT)
        assertThat(supplyProblems(left = 28.0, remindAt = Double.NaN)).containsExactly(MedicationProblem.SUPPLY_AMOUNT)
    }
}
