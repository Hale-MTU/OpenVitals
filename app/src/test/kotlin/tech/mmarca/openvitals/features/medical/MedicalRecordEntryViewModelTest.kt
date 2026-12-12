package tech.mmarca.openvitals.features.medical

import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.data.repository.contract.FakeMedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.FakeVisitReminderRepository
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsPreferences
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medical.ManualReference
import tech.mmarca.openvitals.domain.medical.ReminderLeadUnit
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.VisitReminderLead
import tech.mmarca.openvitals.domain.medical.ObservationMeasure
import tech.mmarca.openvitals.domain.model.MedicalCategory
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.usecase.SaveManualMedicalRecordUseCase
import tech.mmarca.openvitals.util.MainDispatcherRule

class MedicalRecordEntryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakePreferences(
        override var firstPermissionRequestDone: Boolean = true,
        override var betaNoticeSeen: Boolean = true,
    ) : MedicalRecordsPreferences

    private val repository = FakeMedicalRecordsRepository()
    private val preferences = FakePreferences()
    private val today = LocalDate.of(2026, 9, 29)

    private val reminders = FakeVisitReminderRepository()

    private fun viewModel(kind: ManualRecordKind?, editId: String? = null, followUpOf: String? = null) =
        MedicalRecordEntryViewModel(repository, preferences, SaveManualMedicalRecordUseCase(repository), kind, editId, followUpOf, reminders) { today }

    /** A manual source with the owner, a doctor and a visit to that doctor a month ago. */
    private fun seedVisit() {
        repository.addSource("manual", "Entered in OpenVitals", baseUri = ManualFhirWriter.SourceBaseUri)
        repository.add("manual", "Patient", "self", """{"resourceType":"Patient","id":"self","name":[{"family":"Lee"}]}""")
        repository.add("manual", "Practitioner", "p1", """{"resourceType":"Practitioner","id":"p1","name":[{"text":"Dr Okafor"}]}""")
        repository.add(
            "manual", "Encounter", "e1",
            """{"resourceType":"Encounter","id":"e1","status":"finished","class":{"code":"AMB"},"type":[{"text":"Cardiology check"}],""" +
                """"period":{"start":"2026-08-29"},"participant":[{"individual":{"reference":"Practitioner/p1","display":"Dr Okafor"}}]}""",
        )
    }

    @Test
    fun `a follow-up starts as a planned visit to the same doctor six months on, and saves with its reminder`() = runTest {
        seedVisit()
        val vm = viewModel(ManualRecordKind.VISIT, followUpOf = "e1")
        val draft = vm.uiState.value.draft

        assertThat(draft?.status).isEqualTo("planned")
        assertThat(draft?.date).isEqualTo(LocalDate.of(2027, 2, 28))
        assertThat(draft?.doctor?.id).isEqualTo("p1")
        assertThat(vm.uiState.value.followUpFrom).isEqualTo(LocalDate.of(2026, 8, 29))
        assertThat(vm.uiState.value.takesReminder).isTrue()

        // A custom lead with no days typed yet holds the save back.
        vm.updateReminder(VisitReminderLead(0, ReminderLeadUnit.DAYS))
        assertThat(vm.uiState.value.canSave(today)).isFalse()

        vm.updateReminder(VisitReminderLead(1, ReminderLeadUnit.MONTHS))
        vm.save("Entered in OpenVitals")

        assertThat(vm.uiState.value.saved).isTrue()
        val planned = repository.records.single { it.ref.resourceType == "Encounter" && it.ref.resourceId != "e1" }
        val reminder = reminders.stored.values.single()
        assertThat(reminder.visitId).isEqualTo(planned.ref.resourceId)
        assertThat(reminder.remindOn).isEqualTo(LocalDate.of(2027, 1, 28))
    }

    @Test
    fun `a planned visit saves how often it repeats, and keeps it once marked as seen while its reminder goes`() = runTest {
        seedVisit()
        val vm = viewModel(ManualRecordKind.VISIT)
        vm.update { it.copy(name = "Annual check-up", status = "planned", date = LocalDate.of(2027, 3, 10)) }
        vm.updateRepeat(12)
        vm.updateReminder(VisitReminderLead(1, ReminderLeadUnit.MONTHS))
        vm.save("Entered in OpenVitals")

        val id = repository.records.single { it.ref.resourceType == "Encounter" && it.ref.resourceId != "e1" }.ref.resourceId
        assertThat(reminders.stored[id]?.repeatMonths).isEqualTo(12)
        assertThat(reminders.stored[id]?.remindOn).isEqualTo(LocalDate.of(2027, 2, 10))

        val edit = viewModel(ManualRecordKind.VISIT, editId = id)
        assertThat(edit.uiState.value.repeatMonths).isEqualTo(12)
        edit.update { it.copy(status = "finished", date = today) }
        edit.save("Entered in OpenVitals")

        assertThat(reminders.stored[id]?.hasReminder).isFalse()
        assertThat(reminders.stored[id]?.repeatMonths).isEqualTo(12)
    }

    @Test
    fun `a saved doctor removed from the list is deleted, leaves the field, and is offered no more`() = runTest {
        seedVisit()
        val vm = viewModel(ManualRecordKind.VISIT)
        val doctor = vm.uiState.value.directory.practitioners.single()
        vm.update { it.copy(doctor = doctor) }

        // A name typed but never saved has no record to delete.
        vm.forget(ManualReference(ManualReference.Practitioner, "Dr New"))
        assertThat(vm.uiState.value.directory.practitioners).containsExactly(doctor)

        vm.forget(doctor)

        assertThat(vm.uiState.value.directory.practitioners).isEmpty()
        assertThat(vm.uiState.value.draft?.doctor).isNull()
        assertThat(repository.records.none { it.ref.resourceType == "Practitioner" }).isTrue()
        // The visit that named the doctor keeps the name it carries.
        assertThat(repository.records.single { it.ref.resourceId == "e1" }.json).contains("Dr Okafor")
    }

    @Test
    fun `an edit shows the visit's reminder, and a visit that is no longer ahead loses it`() = runTest {
        seedVisit()
        repository.add(
            "manual", "Encounter", "e2",
            """{"resourceType":"Encounter","id":"e2","status":"planned","class":{"code":"AMB"},"type":[{"text":"Check"}],"period":{"start":"2026-09-20"}}""",
        )
        val lead = VisitReminderLead(2, ReminderLeadUnit.WEEKS)
        reminders.stored["e2"] = VisitReminder.of("e2", LocalDate.of(2026, 9, 20), lead, java.time.Instant.parse("2026-09-01T10:00:00Z"))
        val vm = viewModel(ManualRecordKind.VISIT, editId = "e2")

        assertThat(vm.uiState.value.reminderLead).isEqualTo(lead)

        vm.update { it.copy(status = "finished") }
        assertThat(vm.uiState.value.takesReminder).isFalse()
        vm.save("Entered in OpenVitals")

        assertThat(vm.uiState.value.saved).isTrue()
        assertThat(reminders.stored["e2"]?.isRemoved).isTrue()
    }

    @Test
    fun `a new vaccine starts dated today and cannot be saved without a name`() = runTest {
        repository.addSource("clinic", "Clinic", packageName = "com.example.clinic")
        repository.add("clinic", "Patient", "p1", """{"resourceType":"Patient","id":"p1","name":[{"family":"Lee"}]}""")
        val vm = viewModel(ManualRecordKind.VACCINE)

        assertThat(vm.uiState.value.draft?.date).isEqualTo(today)
        assertThat(vm.uiState.value.needsIdentity).isFalse()
        assertThat(vm.uiState.value.canSave(today)).isFalse()

        vm.update { it.copy(name = "Tetanus") }
        vm.save("Entered in OpenVitals")

        assertThat(vm.uiState.value.saved).isTrue()
        assertThat(repository.records.map { it.ref.resourceType }).containsAtLeast("Patient", "Immunization")
    }

    @Test
    fun `a new lab result starts dated today and saves once it has a result`() = runTest {
        repository.addSource("clinic", "Clinic", packageName = "com.example.clinic")
        repository.add("clinic", "Patient", "p1", """{"resourceType":"Patient","id":"p1","name":[{"family":"Lee"}]}""")
        val vm = viewModel(ManualRecordKind.LAB_RESULT)

        assertThat(vm.uiState.value.draft?.date).isEqualTo(today)
        vm.update { it.copy(name = "Glucose") }
        assertThat(vm.uiState.value.canSave(today)).isFalse()

        vm.update { it.copy(result = "5.4", unit = "mmol/L") }
        vm.save("Entered in OpenVitals")

        assertThat(vm.uiState.value.saved).isTrue()
        assertThat(repository.records.map { it.ref.resourceType }).contains("Observation")
    }

    @Test
    fun `a vital sign is saved where Health Connect files vital signs`() = runTest {
        repository.addSource("clinic", "Clinic", packageName = "com.example.clinic")
        repository.add("clinic", "Patient", "p1", """{"resourceType":"Patient","id":"p1","name":[{"family":"Lee"}]}""")
        val vm = viewModel(ManualRecordKind.VITAL_SIGN)

        vm.update { it.copy(measure = ObservationMeasure.HEART_RATE, name = "Heart rate") }
        assertThat(vm.uiState.value.canSave(today)).isFalse()
        vm.update { it.copy(result = "64") }
        vm.save("Entered in OpenVitals")

        assertThat(vm.uiState.value.saved).isTrue()
        assertThat(repository.records.single { it.ref.resourceType == "Observation" }.category).isEqualTo(MedicalCategory.VITAL_SIGNS)
        assertThat(ManualRecordKind.of("Observation", MedicalCategory.VITAL_SIGNS)).isEqualTo(ManualRecordKind.VITAL_SIGN)
    }

    @Test
    fun `with no Patient to read, the first entry asks for the owner's name before it saves`() = runTest {
        val vm = viewModel(ManualRecordKind.CONDITION)
        vm.update { it.copy(name = "Asthma") }

        assertThat(vm.uiState.value.needsIdentity).isTrue()
        assertThat(vm.uiState.value.canSave(today)).isFalse()

        vm.updateOwner { it.copy(givenName = "Robin Ann", familyName = "Moss") }
        vm.save("Entered in OpenVitals")

        assertThat(vm.uiState.value.saved).isTrue()
        val owner = repository.records.single { it.ref.resourceType == "Patient" }
        assertThat(owner.json).contains("\"given\":[\"Robin\",\"Ann\"]")
    }

    @Test
    fun `an edit opens with the stored record's fields`() = runTest {
        val first = viewModel(ManualRecordKind.MEDICATION).apply {
            updateOwner { it.copy(familyName = "Moss") }
            update { it.copy(name = "Metformin", detail = "500 mg twice a day", status = "stopped") }
            save("Entered in OpenVitals")
        }
        assertThat(first.uiState.value.saved).isTrue()
        val id = repository.records.single { it.ref.resourceType == "MedicationStatement" }.ref.resourceId

        val edit = viewModel(ManualRecordKind.MEDICATION, editId = id)

        assertThat(edit.uiState.value.isEdit).isTrue()
        assertThat(edit.uiState.value.draft?.name).isEqualTo("Metformin")
        assertThat(edit.uiState.value.draft?.detail).isEqualTo("500 mg twice a day")
        assertThat(edit.uiState.value.draft?.status).isEqualTo("stopped")
    }

    @Test
    fun `a medication's nutrients are typed per unit, saved as its own Medication, and shown again on edit`() = runTest {
        seedVisit()
        val vm = viewModel(ManualRecordKind.MEDICATION)
        vm.update { it.copy(name = "Vitamin D3") }
        vm.addNutrient(NutritionNutrient.VITAMIN_D)
        vm.setNutrientAmount(NutritionNutrient.VITAMIN_D, "abc")
        val refused = vm.uiState.value.canSave(today)
        vm.setNutrientAmount(NutritionNutrient.VITAMIN_D, "25")

        vm.save("Entered in OpenVitals")
        val id = repository.records.single { it.ref.resourceType == "MedicationStatement" }.ref.resourceId
        val reopened = viewModel(ManualRecordKind.MEDICATION, editId = id).uiState.value

        assertThat(refused).isFalse()
        assertThat(vm.uiState.value.saved).isTrue()
        assertThat(repository.records.single { it.ref.resourceType == "Medication" }.ref.resourceId).isEqualTo(id)
        assertThat(reopened.draft?.name).isEqualTo("Vitamin D3")
        assertThat(reopened.nutrientRows.map { it.nutrient to it.amountText }).containsExactly(NutritionNutrient.VITAMIN_D to "25")
    }

    @Test
    fun `without write access nothing saves, and the first request asks for every permission`() = runTest {
        repository.writable = false
        preferences.firstPermissionRequestDone = false
        val vm = viewModel(ManualRecordKind.ALLERGY)
        vm.update { it.copy(name = "Peanut") }

        assertThat(vm.uiState.value.canWrite).isFalse()
        assertThat(vm.uiState.value.canSave(today)).isFalse()
        assertThat(vm.permissionsToRequest()).isEqualTo(repository.permissions)
        vm.onPermissionsRequested()
        assertThat(vm.permissionsToRequest()).isEqualTo(repository.writePermissions)
    }

    @Test
    fun `a link with no kind is a missing argument`() = runTest {
        assertThat(viewModel(null).uiState.value.error).isEqualTo(ScreenError.MissingArgument)
    }
}
