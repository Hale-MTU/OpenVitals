package tech.mmarca.openvitals.features.medical

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.core.presentation.ScreenError
import java.time.Instant
import java.time.LocalDate
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.domain.medical.ContactSystem
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medication.Medication
import tech.mmarca.openvitals.domain.medication.MedicationOrigin
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.data.repository.contract.FakeMedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.FakeVisitReminderRepository
import tech.mmarca.openvitals.domain.medical.ReminderLeadUnit
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.VisitReminderLead
import tech.mmarca.openvitals.navigation.MEDICAL_MANUAL_SOURCE
import tech.mmarca.openvitals.domain.medical.SummaryField
import tech.mmarca.openvitals.domain.medical.SummaryValue
import tech.mmarca.openvitals.domain.model.MedicalCategory
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import tech.mmarca.openvitals.util.MainDispatcherRule

class MedicalRecordDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeMedicalRecordsRepository().apply {
        addSource("clinic", "Clinic", baseUri = "https://clinic.example/fhir")
        addSource("portal", "Portal", packageName = "com.example.portal")
        add(
            "clinic", "Immunization", "i1",
            """{"resourceType":"Immunization","id":"i1","status":"completed","vaccineCode":{"text":"Tdap"},""" +
                """"occurrenceDateTime":"2019-03-14","lotNumber":"L1",""" +
                """"performer":[{"actor":{"reference":"Practitioner/p1"}},{"actor":{"reference":"Practitioner/p2","display":"Nurse Kim"}},""" +
                """{"actor":{"reference":"Practitioner/p3"}}]}""",
        )
        add("clinic", "Practitioner", "p1", """{"resourceType":"Practitioner","id":"p1","name":[{"given":["Sam"],"family":"Rivera"}]}""")
        add("portal", "Condition", "c1", """{"resourceType":"Condition","id":"c1","code":{"text":"Asthma"}}""")
    }

    private fun viewModel(ref: MedicalRecordRef?) =
        MedicalRecordDetailViewModel(repository, mainDispatcherRule.dispatcherProvider, ref)

    private val immunization = MedicalRecordRef("clinic", "Immunization", "i1")

    @Test
    fun `a record shows its title, status, date, details and source`() = runTest {
        val state = viewModel(immunization).uiState.value

        assertThat(state.title).isEqualTo(MedicalValue("Tdap"))
        assertThat(state.status).isEqualTo("completed")
        assertThat(state.date?.text).isEqualTo("2019-03-14")
        assertThat(state.details).contains(MedicalDetailRow(SummaryField.LOT_NUMBER, MedicalValue("L1")))
        assertThat(state.sourceName).isEqualTo("Clinic")
        assertThat(state.sourceUri).isEqualTo("https://clinic.example/fhir")
        assertThat(state.writtenByThisApp).isTrue()
        assertThat(state.rawJson).contains("\n")
    }

    @Test
    fun `how often a medication is taken reaches the screen as a timing, for it to put into words`() = runTest {
        repository.add(
            "clinic", "MedicationStatement", "m1",
            """{"resourceType":"MedicationStatement","id":"m1","status":"active","medicationCodeableConcept":{"text":"Metformin"},""" +
                """"dosage":[{"text":"With meals","timing":{"repeat":{"frequency":2,"period":1,"periodUnit":"d"}}}],"note":[{"text":"Since the check-up"}]}""",
        )

        val details = viewModel(MedicalRecordRef("clinic", "MedicationStatement", "m1")).uiState.value.details

        assertThat(details).containsExactly(
            MedicalDetailRow(SummaryField.DOSAGE, MedicalValue("With meals")),
            MedicalDetailRow(SummaryField.TIMING, MedicalValue(text = null, timing = SummaryValue.Timing(frequency = 2, period = 1, periodUnit = "d"))),
            MedicalDetailRow(SummaryField.NOTE, MedicalValue("Since the check-up")),
        ).inOrder()
    }

    @Test
    fun `a medication's record knows the tracked medication it belongs to`() = runTest {
        val statement = """{"resourceType":"MedicationStatement","id":"%s","status":"active","medicationCodeableConcept":{"text":"Metformin"}}"""
        repository.addSource("manual", "Entered in OpenVitals", baseUri = ManualFhirWriter.SourceBaseUri)
        repository.add("manual", "MedicationStatement", "med-1", statement.format("med-1"))
        repository.add("manual", "MedicationStatement", "med-2", statement.format("med-2"))
        repository.add("portal", "MedicationStatement", "rx-7", statement.format("rx-7"))
        repository.add("clinic", "MedicationStatement", "med-1", statement.format("med-1"))
        fun medication(id: String, origin: MedicationOrigin? = null) = MedicationPlan(
            Medication(id = id, name = "Metformin", startDate = LocalDate.of(2026, 3, 1), createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH, origin = origin),
        )
        val medications = FakeMedicationRepository().apply {
            stored["med-1"] = medication("med-1")
            stored["linked"] = medication("linked", MedicationOrigin("https://portal.example/fhir", "MedicationStatement", "rx-7"))
        }
        repository.sources.replaceAll { if (it.id == "portal") it.copy(fhirBaseUri = "https://portal.example/fhir/") else it }
        fun state(source: String, id: String) = MedicalRecordDetailViewModel(
            repository, mainDispatcherRule.dispatcherProvider, MedicalRecordRef(source, "MedicationStatement", id), medications = medications,
        ).uiState.value

        // The tracker's own copy has the medication's id; a record of another source is the one it was tracked from.
        assertThat(state("manual", "med-1").trackedMedicationId).isEqualTo("med-1")
        assertThat(state("portal", "rx-7").trackedMedicationId).isEqualTo("linked")
        // Entered by hand and not tracked, and another source's record that only shares an id: neither is anyone's.
        assertThat(state("manual", "med-2").trackedMedicationId).isNull()
        assertThat(state("clinic", "med-1").trackedMedicationId).isNull()
        assertThat(state("manual", "med-2").isMedication).isTrue()
        assertThat(viewModel(immunization).uiState.value.isMedication).isFalse()
    }

    @Test
    fun `references show the named record's name, else its display, else the reference`() = runTest {
        val performers = viewModel(immunization).uiState.value.details.filter { it.field == SummaryField.PERFORMER }

        assertThat(performers.map { it.value.text }).containsExactly("Sam Rivera", "Nurse Kim", "Practitioner/p3").inOrder()
    }

    @Test
    fun `a visit shows how its doctor and its clinic are reached, and nothing for one it cannot read`() = runTest {
        repository.add(
            "clinic", "Encounter", "e1",
            """{"resourceType":"Encounter","id":"e1","status":"finished","class":{"code":"AMB"},""" +
                """"participant":[{"individual":{"reference":"Practitioner/p9"}},{"individual":{"reference":"Practitioner/p1"}},""" +
                """{"individual":{"reference":"Practitioner/gone","display":"Dr Gone"}}],"serviceProvider":{"reference":"Organization/o9"}}""",
        )
        repository.add(
            "clinic", "Practitioner", "p9",
            """{"resourceType":"Practitioner","id":"p9","name":[{"text":"Dr Okafor"}],"telecom":[""" +
                """{"system":"phone","value":"555 0100"},{"system":"url","value":"https://clinic.example/book"}]}""",
        )
        repository.add(
            "clinic", "Organization", "o9",
            """{"resourceType":"Organization","id":"o9","name":"St. Mary's","telecom":[{"system":"email","value":"desk@example.org"}]}""",
        )

        val state = viewModel(MedicalRecordRef("clinic", "Encounter", "e1")).uiState.value

        assertThat(state.contacts).containsExactly(
            MedicalContactGroup("St. Mary's", listOf(SummaryValue.Contact(ContactSystem.EMAIL, "desk@example.org"))),
            MedicalContactGroup(
                "Dr Okafor",
                listOf(SummaryValue.Contact(ContactSystem.PHONE, "555 0100"), SummaryValue.Contact(ContactSystem.LINK, "https://clinic.example/book")),
            ),
        ).inOrder()
        // The doctor's own record shows them as its rows.
        val doctor = viewModel(MedicalRecordRef("clinic", "Practitioner", "p9")).uiState.value
        assertThat(doctor.details.mapNotNull { it.value.contact?.system }).containsExactly(ContactSystem.PHONE, ContactSystem.LINK).inOrder()
        assertThat(doctor.contacts).isEmpty()
    }

    @Test
    fun `a visit typed here offers a follow-up, planned or not, and a planned one shows its reminder, which goes with it when deleted`() = runTest {
        repository.addSource("manual", "Entered in OpenVitals", baseUri = ManualFhirWriter.SourceBaseUri)
        repository.add("manual", "Encounter", "seen", """{"resourceType":"Encounter","id":"seen","status":"finished","class":{"code":"AMB"}}""")
        repository.add("manual", "Encounter", "ahead", """{"resourceType":"Encounter","id":"ahead","status":"planned","class":{"code":"AMB"}}""")
        repository.add("clinic", "Encounter", "theirs", """{"resourceType":"Encounter","id":"theirs","status":"finished","class":{"code":"AMB"}}""")
        val reminders = FakeVisitReminderRepository()
        val reminder = VisitReminder.of("ahead", LocalDate.of(2027, 3, 15), VisitReminderLead(1, ReminderLeadUnit.MONTHS), Instant.parse("2026-09-01T10:00:00Z"))
        reminders.stored["ahead"] = reminder
        fun open(source: String, id: String) =
            MedicalRecordDetailViewModel(repository, mainDispatcherRule.dispatcherProvider, MedicalRecordRef(source, "Encounter", id), reminders = reminders)

        assertThat(open("manual", "seen").uiState.value.canPlanFollowUp).isTrue()
        assertThat(open("clinic", "theirs").uiState.value.canPlanFollowUp).isFalse()
        val ahead = open("manual", "ahead")
        assertThat(ahead.uiState.value.canPlanFollowUp).isTrue()
        assertThat(ahead.uiState.value.reminder).isEqualTo(reminder)
        assertThat(ahead.uiState.value.showsReminder).isTrue()
        // A visit already seen shows its repeat, but a reminder to book it no longer means anything.
        reminders.stored["seen"] = VisitReminder.of("seen", LocalDate.of(2026, 9, 1), VisitReminderLead(1, ReminderLeadUnit.MONTHS), Instant.parse("2026-08-01T10:00:00Z"), repeatMonths = 12)
        val seen = open("manual", "seen").uiState.value
        assertThat(seen.reminder?.repeatMonths).isEqualTo(12)
        assertThat(seen.showsReminder).isFalse()

        // A reminder's link names the manual source by a placeholder, which is looked up on this phone.
        val linked = open(MEDICAL_MANUAL_SOURCE, "ahead")
        assertThat(linked.uiState.value.ref).isEqualTo(MedicalRecordRef("manual", "Encounter", "ahead"))
        assertThat(open(MEDICAL_MANUAL_SOURCE, "nowhere").uiState.value.error).isEqualTo(ScreenError.NotFound)

        linked.delete()

        assertThat(linked.uiState.value.deleted).isTrue()
        assertThat(reminders.stored["ahead"]?.isRemoved).isTrue()
    }

    @Test
    fun `a reference into a declined category says access is needed`() = runTest {
        repository.readable = MedicalCategory.entries.toSet() - MedicalCategory.PRACTITIONER_DETAILS
        repository.writable = false

        val performers = viewModel(immunization).uiState.value.details.filter { it.field == SummaryField.PERFORMER }

        assertThat(performers[0].value).isEqualTo(MedicalValue(null, needsAccess = MedicalCategory.PRACTITIONER_DETAILS))
        assertThat(performers[1].value.text).isEqualTo("Nurse Kim")
    }

    @Test
    fun `a record another app wrote says so`() = runTest {
        val state = viewModel(MedicalRecordRef("portal", "Condition", "c1")).uiState.value

        assertThat(state.writtenByThisApp).isFalse()
        assertThat(state.sourceName).isEqualTo("Portal")
    }

    @Test
    fun `deleting this app's record removes it and closes the screen`() = runTest {
        val vm = viewModel(immunization)

        vm.delete()

        assertThat(vm.uiState.value.deleted).isTrue()
        assertThat(repository.records.map { it.ref }).doesNotContain(immunization)
    }

    @Test
    fun `a medication shows what one unit of its own Medication holds, and deleting it takes that Medication along`() = runTest {
        repository.add(
            "clinic", "MedicationStatement", "d3",
            """{"resourceType":"MedicationStatement","id":"d3","status":"active","medicationReference":{"reference":"Medication/d3","display":"Vitamin D3"}}""",
        )
        repository.add(
            "clinic", "Medication", "d3",
            """{"resourceType":"Medication","id":"d3","code":{"text":"Vitamin D3"},"ingredient":[{"itemCodeableConcept":{"text":"Vitamin D"},""" +
                """"strength":{"numerator":{"value":25,"unit":"µg"},"denominator":{"value":1}}}]}""",
            MedicalCategory.MEDICATIONS,
        )
        val vm = viewModel(MedicalRecordRef("clinic", "MedicationStatement", "d3"))
        val details = vm.uiState.value.details

        vm.delete()

        assertThat(details).contains(MedicalDetailRow(SummaryField.INGREDIENT, MedicalValue("Vitamin D 25 µg / 1")))
        assertThat(repository.records.map { it.ref.resourceType to it.ref.resourceId }).containsNoneOf("MedicationStatement" to "d3", "Medication" to "d3")
    }

    @Test
    fun `a delete Health Connect refuses keeps the record and reports why`() = runTest {
        val vm = viewModel(MedicalRecordRef("portal", "Condition", "c1"))

        vm.delete()

        assertThat(vm.uiState.value.deleted).isFalse()
        assertThat(vm.uiState.value.deleteError).isNotNull()
        vm.consumeDeleteError()
        assertThat(vm.uiState.value.deleteError).isNull()
        assertThat(repository.records.map { it.ref }).contains(MedicalRecordRef("portal", "Condition", "c1"))
    }

    @Test
    fun `a record that is gone is not found, and a broken link is a missing argument`() = runTest {
        assertThat(viewModel(MedicalRecordRef("clinic", "Immunization", "gone")).uiState.value.error)
            .isEqualTo(ScreenError.NotFound)
        assertThat(viewModel(null).uiState.value.error).isEqualTo(ScreenError.MissingArgument)
    }
}
