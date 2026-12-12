package tech.mmarca.openvitals.features.medications

import android.util.Log
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.data.repository.contract.NutritionRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.model.NutritionWriteRequest
import tech.mmarca.openvitals.features.medications.MedicationTestData.Today
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan

/** A taken dose of a medication that holds nutrients writes its record, one taken back removes it, and nothing else calls Health Connect. */
class MedicationDoseNutritionTest {

    private val takenAt = Instant.parse("2026-03-10T07:05:00Z")
    private val repository = FakeMedicationRepository().apply {
        stored["d3"] = plan("d3", "Vitamin D3").let { it.copy(medication = it.medication.copy(nutrients = mapOf(NutritionNutrient.VITAMIN_D to 0.000025))) }
        stored["met"] = plan("met", "Metformin")
    }
    private val nutrition = mockk<NutritionRepository>(relaxed = true) {
        coEvery { hasNutritionWritePermission() } returns true
    }
    private val doseNutrition = HealthConnectMedicationDoseNutrition(repository, nutrition)

    private fun dose(medicationId: String = "d3", status: DoseStatus = DoseStatus.TAKEN) =
        DoseLog(medicationId, "2026-03-10T08:00", Today, status, updatedAt = takenAt, quantity = 2.0.takeIf { status == DoseStatus.TAKEN }, takenAt = takenAt.takeIf { status == DoseStatus.TAKEN })

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `a taken dose writes what its units hold, and one taken back or skipped removes that record`() = runTest {
        val written = slot<NutritionWriteRequest>()
        coEvery { nutrition.writeNutritionEntry(capture(written)) } returns "id"

        doseNutrition.logged(dose())
        doseNutrition.logged(dose(status = DoseStatus.CLEARED))
        doseNutrition.logged(dose(status = DoseStatus.SKIPPED))

        assertThat(written.captured.nutrientValues.getValue(NutritionNutrient.VITAMIN_D)).isWithin(1e-12).of(0.00005)
        assertThat(written.captured.clientRecordId).isEqualTo("openvitals_medication_d3_2026-03-10T08:00")
        coVerify(exactly = 2) { nutrition.deleteNutritionEntriesByClientRecordId(listOf("openvitals_medication_d3_2026-03-10T08:00")) }
    }

    @Test
    fun `a medication that holds nothing, or one now deleted, makes no call at all`() = runTest {
        doseNutrition.logged(dose("met"))
        doseNutrition.logged(dose("met", DoseStatus.CLEARED))
        doseNutrition.logged(dose("gone"))

        confirmVerified(nutrition)
    }

    @Test
    fun `without leave to write nutrition nothing is written, and a refusal does not reach the dose`() = runTest {
        coEvery { nutrition.hasNutritionWritePermission() } returns false
        doseNutrition.logged(dose())
        coEvery { nutrition.hasNutritionWritePermission() } returns true
        coEvery { nutrition.writeNutritionEntry(any()) } throws IllegalStateException("rate limited")
        doseNutrition.logged(dose())

        coVerify(exactly = 1) { nutrition.writeNutritionEntry(any()) }
    }
}
