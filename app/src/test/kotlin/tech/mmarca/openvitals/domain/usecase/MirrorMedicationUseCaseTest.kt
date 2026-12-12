package tech.mmarca.openvitals.domain.usecase

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.FakeMedicalRecordsRepository
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualMedicationIngredients
import tech.mmarca.openvitals.domain.medical.ManualRecordDraft
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medical.PatientIdentity
import tech.mmarca.openvitals.domain.medical.obj
import tech.mmarca.openvitals.domain.medical.objects
import tech.mmarca.openvitals.domain.medical.string
import tech.mmarca.openvitals.domain.medication.DoseTime
import tech.mmarca.openvitals.domain.medication.Medication
import tech.mmarca.openvitals.domain.medication.MedicationOrigin
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.ScheduleVersion
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import tech.mmarca.openvitals.domain.model.NutritionNutrient

/** A tracked medication is kept in medical records too, where there are any, and the tracker never depends on it. */
class MirrorMedicationUseCaseTest {

    private val repository = FakeMedicalRecordsRepository()
    private val save = SaveManualMedicalRecordUseCase(repository)
    private val mirror = MirrorMedicationUseCase(repository, save)
    private val now = ZonedDateTime.of(2026, 3, 10, 10, 15, 0, 0, ZoneId.of("Europe/Madrid"))
    private val start = LocalDate.of(2026, 3, 1)
    private val created = Instant.parse("2026-03-01T09:00:00Z")

    private fun plan(name: String = "Metformin", updatedAt: Instant = created, vararg times: String = arrayOf("08:00", "20:00")) = MedicationPlan(
        Medication(id = "med-1", name = name, startDate = start, createdAt = created, updatedAt = updatedAt),
        listOf(ScheduleVersion(LocalDateTime.of(start, LocalTime.MIDNIGHT), ScheduleRule.Daily, times.map { DoseTime(LocalTime.parse(it)) })),
    )

    private suspend fun write(plan: MedicationPlan = plan()) = mirror(plan, "Every day", "Entered in OpenVitals", now)

    /** The owner's record is there once anything was entered by hand. */
    private suspend fun ownerKnown() {
        save(ManualRecordDraft(ManualRecordKind.ALLERGY, name = "Peanut"), now.toLocalDate(), "Entered in OpenVitals", PatientIdentity(listOf("Robin"), listOf("Moss"), null))
    }

    private fun statements() = repository.records.filter { it.ref.resourceType == "MedicationStatement" }

    @Test
    fun `a phone without medical records keeps the medication in the tracker alone`() = runTest {
        repository.available = false

        assertThat(write()).isEqualTo(MedicationRecordState.Unavailable)
        assertThat(repository.records).isEmpty()
    }

    @Test
    fun `without the write grant nothing is written and the state says so`() = runTest {
        repository.writable = false
        repository.readable = emptySet()

        assertThat(write()).isEqualTo(MedicationRecordState.NeedsWriteAccess)
        assertThat(repository.records).isEmpty()
    }

    @Test
    fun `before the owner's name is known nothing is written, not even the source`() = runTest {
        assertThat(write()).isEqualTo(MedicationRecordState.NeedsOwnerName)
        assertThat(repository.records).isEmpty()
        assertThat(repository.sources).isEmpty()
    }

    @Test
    fun `the medication becomes a record with its own id, in the source of records entered by hand`() = runTest {
        ownerKnown()

        val state = write() as MedicationRecordState.Mirrored

        val record = statements().single()
        assertThat(state.ref).isEqualTo(record.ref)
        assertThat(record.ref.resourceId).isEqualTo("med-1")
        assertThat(repository.sources.single().fhirBaseUri).isEqualTo(ManualFhirWriter.SourceBaseUri)
        val json = Json.parseToJsonElement(record.json).jsonObject
        assertThat(json.obj("medicationCodeableConcept")?.string("text")).isEqualTo("Metformin")
        assertThat(json.string("status")).isEqualTo("active")
        assertThat(json.objects("dosage").single().string("text")).isEqualTo("Every day")
    }

    @Test
    fun `looking again writes nothing while the record says the same`() = runTest {
        ownerKnown()
        write()
        val written = statements().single()

        val state = write()

        assertThat(state).isInstanceOf(MedicationRecordState.Mirrored::class.java)
        assertThat(statements().single()).isSameInstanceAs(written)
    }

    @Test
    fun `an edit updates the same record`() = runTest {
        ownerKnown()
        write()

        write(plan(name = "Metformin XR", updatedAt = Instant.parse("2026-03-10T09:00:00Z"), "09:00"))

        val json = Json.parseToJsonElement(statements().single().json).jsonObject
        assertThat(json.obj("medicationCodeableConcept")?.string("text")).isEqualTo("Metformin XR")
        assertThat(json.obj("meta")?.string("lastUpdated")).isEqualTo("2026-03-10T09:00:00Z")
        assertThat(json.objects("dosage").single().obj("timing")?.obj("repeat").toString()).contains("\"frequency\":1")
    }

    @Test
    fun `a record the medication was tracked from keeps what the tracker does not say`() = runTest {
        ownerKnown()
        save(
            ManualRecordDraft(ManualRecordKind.MEDICATION, name = "Metformin", reason = "Diabetes", detail = "One with breakfast"),
            now.toLocalDate(),
            "Entered in OpenVitals",
            editId = "med-1",
        )

        write()

        val json = Json.parseToJsonElement(statements().single().json).jsonObject
        assertThat(json.objects("reasonCode").single().string("text")).isEqualTo("Diabetes")
        assertThat(json.objects("dosage").single().string("text")).isEqualTo("Every day")
    }

    @Test
    fun `a medication tracked from another source's record points at it and gets no twin`() = runTest {
        ownerKnown()
        repository.addSource("portal", "Portal", packageName = "com.example.portal", baseUri = "https://portal.example/fhir")
        val origin = MedicationOrigin("https://portal.example/fhir/", "MedicationRequest", "rx-7")
        val linked = plan().let { it.copy(medication = it.medication.copy(origin = origin)) }

        val there = write(linked)
        repository.sources.removeAll { it.id == "portal" }
        val gone = write(linked)

        assertThat(there).isEqualTo(MedicationRecordState.Linked(MedicalRecordRef("portal", "MedicationRequest", "rx-7")))
        assertThat(gone).isEqualTo(MedicationRecordState.Linked(null))
        assertThat(statements()).isEmpty()
    }

    @Test
    fun `a medication that holds nutrients is written with its own Medication, written once, and deleted with it`() = runTest {
        ownerKnown()
        val vitaminD = plan(name = "Vitamin D3").let { it.copy(medication = it.medication.copy(nutrients = mapOf(NutritionNutrient.VITAMIN_D to 0.000025))) }

        write(vitaminD)
        val medication = repository.records.single { it.ref.resourceType == "Medication" }
        write(vitaminD)
        val statement = Json.parseToJsonElement(statements().single().json).jsonObject
        val again = repository.records.single { it.ref.resourceType == "Medication" }
        mirror.remove("med-1")

        assertThat(statement.obj("medicationReference")?.string("reference")).isEqualTo("Medication/med-1")
        assertThat(ManualMedicationIngredients.nutrientsOf(Json.parseToJsonElement(medication.json).jsonObject))
            .containsExactly(NutritionNutrient.VITAMIN_D, 0.000025)
        assertThat(again).isSameInstanceAs(medication)
        assertThat(repository.records.map { it.ref.resourceType }).containsExactly("Patient", "AllergyIntolerance")
    }

    @Test
    fun `deleting the medication deletes its record and nothing else`() = runTest {
        ownerKnown()
        write()

        mirror.remove("med-1")
        mirror.remove("med-1")

        assertThat(statements()).isEmpty()
        assertThat(repository.records.map { it.ref.resourceType }).containsExactly("Patient", "AllergyIntolerance")
    }

    @Test
    fun `removing does nothing where there is no way to`() = runTest {
        ownerKnown()
        write()
        repository.writable = false

        mirror.remove("med-1")

        assertThat(statements()).hasSize(1)
    }
}
