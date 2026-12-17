package tech.mmarca.openvitals.features.medications

import com.google.common.truth.Truth.assertThat
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.data.repository.contract.FakeMedicalRecordsRepository
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualRecordDraft
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.MedicationOrigin
import tech.mmarca.openvitals.domain.medication.MedicationSupply
import tech.mmarca.openvitals.domain.model.MedicalCategory
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import java.time.LocalDate
import tech.mmarca.openvitals.data.repository.contract.FakeMedicationRepository
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.usecase.MedicationRecordState
import tech.mmarca.openvitals.domain.medication.MedicationCoding
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationProblem
import tech.mmarca.openvitals.domain.medication.MedicationStrength
import tech.mmarca.openvitals.domain.medication.MedicineCatalog
import tech.mmarca.openvitals.domain.medication.MedicineList
import tech.mmarca.openvitals.domain.medication.MedicineSuggestion
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.archived
import tech.mmarca.openvitals.features.medications.MedicationTestData.Now
import tech.mmarca.openvitals.features.medications.reminders.FakeMedicationReminderSettings
import tech.mmarca.openvitals.features.medications.MedicationTestData.Today
import tech.mmarca.openvitals.features.medications.MedicationTestData.at
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan
import tech.mmarca.openvitals.util.MainDispatcherRule

/** What the editor saves: a new medication due from the next minute, and an edit that leaves the past alone. */
class MedicationEditorViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeMedicationRepository()

    /** A small register of two countries, which counts how often it is let go of. */
    private val catalog = object : MedicineCatalog {
        private val list = MedicineList.parse(
            sequenceOf(
                "# source: A register",
                "# data: 2026-11-05",
                "# columns: name\tsubstance\troute\tform\tstrength\tatc\tcode\tcountries",
                "Ibuprofeno Cinfa\tIbuprofen\tOral Use\tTablet\t600 mg\tM01AE01\t664847\tes",
                "Jarabe\tIbuprofen\t\t\t100 mg/5 ml\t\t\tes",
                "Nurofen\tIbuprofen\t\t\t\t\t\txi",
            ),
        )
        var released = 0

        override suspend fun sourcesOf(suggestions: List<MedicineSuggestion>) = list.sourcesOf(suggestions)

        override suspend fun suggest(query: String, country: String?, limit: Int) = list.suggest(query, country, limit)

        override fun release() {
            released++
        }
    }

    private fun editor(editId: String? = null, deviceCountry: String = "es") = MedicationEditorViewModel(
        repository = repository,
        editId = editId,
        catalog = catalog,
        deviceCountry = { deviceCountry },
        clock = { Now },
        newId = { "new-id" },
        recordMirror = recordMirror,
        reminders = reminders,
    )

    private val reminders = FakeMedicationReminderSettings()

    /** What was asked of medical records after a save. */
    private val recordRequests = mutableListOf<String>()
    private val recordMirror = object : MedicationRecordMirror {
        override val writePermissions: Set<String> = emptySet()

        override fun request(medicationId: String) {
            recordRequests += medicationId
        }

        override suspend fun sync(medicationId: String) = MedicationRecordState.Unavailable

        override fun requestRemoval(medicationId: String) = Unit
    }

    private val medicalRecords = FakeMedicalRecordsRepository().apply {
        addSource("manual", "Entered in OpenVitals", baseUri = ManualFhirWriter.SourceBaseUri)
        addSource("portal", "Portal", packageName = "com.example.portal", baseUri = "https://portal.example/fhir")
        add(
            "manual", "MedicationStatement", "rec-1",
            """{"resourceType":"MedicationStatement","id":"rec-1","status":"active","medicationCodeableConcept":{"text":"Metformin"},""" +
                """"effectivePeriod":{"start":"2026-02-01"},"note":[{"text":"Since the check-up"}],""" +
                """"dosage":[{"text":"With meals","timing":{"repeat":{"frequency":2,"period":1,"periodUnit":"d","dayOfWeek":["mon","thu"],""" +
                """"timeOfDay":["21:00:00","09:00:00"]}},"doseAndRate":[{"doseQuantity":{"value":850,"unit":"mg"}}]}]}""",
        )
        add(
            "portal", "MedicationRequest", "rx-7",
            """{"resourceType":"MedicationRequest","id":"rx-7","status":"active","intent":"order","medicationReference":{"reference":"Medication/m9"},""" +
                """"dosageInstruction":[{"asNeededBoolean":true}]}""",
        )
        add("portal", "Medication", "m9", """{"resourceType":"Medication","id":"m9","code":{"text":"Salbutamol"}}""", MedicalCategory.MEDICATIONS)
    }

    private fun tracking(source: String, type: String, id: String) = MedicationEditorViewModel(
        repository = repository,
        editId = null,
        clock = { Now },
        newId = { "new-id" },
        recordMirror = recordMirror,
        trackFrom = MedicalRecordRef(source, type, id),
        medicalRecords = medicalRecords,
    )

    @Test
    fun `tracking a medication entered by hand fills the form from it and makes that record the medication's own`() = runTest {
        val editor = tracking("manual", "MedicationStatement", "rec-1")
        val form = editor.uiState.value

        editor.save()

        assertThat(form.isEdit).isFalse()
        assertThat(form.name).isEqualTo("Metformin")
        assertThat(form.startDate).isEqualTo(LocalDate.of(2026, 2, 1))
        assertThat(form.strength to form.strengthUnit).isEqualTo("850" to "mg")
        assertThat(form.note).isEqualTo("Since the check-up\nWith meals")
        assertThat(form.kind).isEqualTo(ScheduleKind.WEEKDAYS)
        assertThat(form.days).containsExactly(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)
        assertThat(form.times).containsExactly(EditorDoseTime(LocalTime.of(9, 0)), EditorDoseTime(LocalTime.of(21, 0))).inOrder()
        // The medication takes the record's id, so the tracker writes that record and makes no second one.
        val saved = repository.stored.getValue("rec-1").medication
        assertThat(saved.origin).isNull()
        assertThat(recordRequests).containsExactly("rec-1")
    }

    @Test
    fun `tracking another source's record points at it, names it from the medicine it points at, and leaves unsaid times as a new form has them`() = runTest {
        val editor = tracking("portal", "MedicationRequest", "rx-7")
        val form = editor.uiState.value

        editor.save()

        assertThat(form.name).isEqualTo("Salbutamol")
        assertThat(form.kind).isEqualTo(ScheduleKind.AS_NEEDED)
        assertThat(form.times).isEqualTo(MedicationEditorUiState().times)
        val saved = repository.stored.getValue("new-id").medication
        assertThat(saved.origin).isEqualTo(MedicationOrigin("https://portal.example/fhir", "MedicationRequest", "rx-7"))
    }

    @Test
    fun `tracking a record takes the nutrients of its own Medication, and none from another source's drug ingredients`() = runTest {
        val vitaminD = ManualRecordDraft(
            ManualRecordKind.MEDICATION,
            name = "Vitamin D3",
            date = LocalDate.of(2026, 2, 1),
            nutrients = mapOf(NutritionNutrient.VITAMIN_D to 0.000025),
        )
        medicalRecords.add("manual", "MedicationStatement", "rec-2", ManualFhirWriter.resource(vitaminD, "rec-2", Today).toString())
        medicalRecords.add("manual", "Medication", "rec-2", ManualFhirWriter.medication(vitaminD, "rec-2").toString(), MedicalCategory.MEDICATIONS)
        medicalRecords.add(
            "portal", "Medication", "m9",
            """{"resourceType":"Medication","id":"m9","code":{"text":"Salbutamol"},"ingredient":[{"itemCodeableConcept":""" +
                """{"coding":[{"system":"http://snomed.info/sct","code":"372897005"}]},"strength":{"numerator":{"value":100,"code":"ug"}}}]}""",
            MedicalCategory.MEDICATIONS,
        )

        val tracked = tracking("manual", "MedicationStatement", "rec-2")
        val form = tracked.uiState.value
        tracked.save()
        val other = tracking("portal", "MedicationRequest", "rx-7").uiState.value

        assertThat(form.name).isEqualTo("Vitamin D3")
        assertThat(form.nutrientRows.map { it.nutrient to it.amountText }).containsExactly(NutritionNutrient.VITAMIN_D to "25")
        assertThat(repository.stored.getValue("rec-2").medication.nutrients).containsExactly(NutritionNutrient.VITAMIN_D, 0.000025)
        assertThat(other.nutrientRows).isEmpty()
    }

    @Test
    fun `a record that is already a medication's own opens that medication, and one that is gone says so`() = runTest {
        repository.stored["rec-1"] = plan("rec-1", "Metformin XR", ScheduleRule.Daily, at("07:00"))

        val tracked = tracking("manual", "MedicationStatement", "rec-1").uiState.value
        val gone = tracking("manual", "MedicationStatement", "nowhere").uiState.value

        assertThat(tracked.isEdit).isTrue()
        assertThat(tracked.name).isEqualTo("Metformin XR")
        assertThat(gone.error).isEqualTo(ScreenError.NotFound)
    }

    @Test
    fun `a saved medication asks for its record, and one refused does not`() = runTest {
        val editor = editor()

        editor.save()
        editor.update { it.copy(name = "Metformin") }
        editor.save()

        assertThat(recordRequests).containsExactly("new-id")
    }

    @Test
    fun `a new medication is saved with what was typed, due from the minute after`() = runTest {
        val editor = editor()
        editor.update {
            it.copy(
                name = "  Metformin ",
                nickname = "Morning pill",
                form = MedicationForm.CAPSULE,
                strength = "0,5",
                strengthUnit = " g ",
                note = "With food",
                times = listOf(EditorDoseTime(LocalTime.of(20, 0), "2"), EditorDoseTime(LocalTime.of(8, 0), "1")),
            )
        }

        editor.save()

        val plan = repository.stored.getValue("new-id")
        assertThat(editor.uiState.value.saved).isTrue()
        assertThat(plan.medication.name).isEqualTo("Metformin")
        assertThat(plan.medication.nickname).isEqualTo("Morning pill")
        assertThat(plan.medication.form).isEqualTo(MedicationForm.CAPSULE)
        assertThat(plan.medication.strength).isEqualTo(MedicationStrength(0.5, "g"))
        assertThat(plan.medication.startDate).isEqualTo(Today)
        assertThat(plan.medication.createdAt).isEqualTo(Now.toInstant())
        assertThat(plan.versions.single().effectiveFrom).isEqualTo(LocalDateTime.of(2026, 3, 10, 10, 16))
        assertThat(plan.versions.single().times).containsExactly(at("08:00"), at("20:00", 2.0)).inOrder()
    }

    @Test
    fun `whether this phone reminds of a medication opens as stored and is saved apart from it`() = runTest {
        repository.stored["met"] = plan("met", "Metformin")
        reminders.muted += "met"
        val editor = editor(editId = "met")
        assertThat(editor.uiState.value.remindMe).isFalse()

        editor.update { it.copy(remindMe = true) }
        editor.save()
        val added = editor()
        added.update { it.copy(name = "Ibuprofen", remindMe = false) }
        added.save()

        assertThat(reminders.muted).containsExactly("new-id")
        // A new medication is reminded of unless the switch is turned off.
        assertThat(editor().uiState.value.remindMe).isTrue()
    }

    @Test
    fun `a save is refused for each thing wrong, and typing in a field clears what was said of that field alone`() = runTest {
        val editor = editor()
        editor.update {
            it.copy(
                kind = ScheduleKind.WEEKDAYS,
                endDate = Today.minusDays(1),
                strength = "strong",
                times = listOf(EditorDoseTime(LocalTime.of(8, 0), "one"), EditorDoseTime(LocalTime.of(8, 0, 30), "1")),
            )
        }

        editor.save()

        assertThat(editor.uiState.value.problems).containsExactly(
            MedicationProblem.NAME_MISSING,
            MedicationProblem.END_BEFORE_START,
            MedicationProblem.NO_DAYS,
            MedicationProblem.DUPLICATE_TIME,
            MedicationProblem.QUANTITY_NOT_POSITIVE,
            MedicationProblem.STRENGTH_NOT_POSITIVE,
        )
        assertThat(repository.stored).isEmpty()
        editor.update { it.copy(name = "Metformin") }
        editor.update { it.copy(strength = "500") }
        assertThat(editor.uiState.value.problems).containsExactly(
            MedicationProblem.END_BEFORE_START,
            MedicationProblem.NO_DAYS,
            MedicationProblem.DUPLICATE_TIME,
            MedicationProblem.QUANTITY_NOT_POSITIVE,
        )
        // Another kind of schedule asks other things: what the old one was refused for goes.
        editor.update { it.copy(kind = ScheduleKind.DAILY) }
        assertThat(editor.uiState.value.problems).containsExactly(MedicationProblem.END_BEFORE_START)
    }

    @Test
    fun `leaving asks first only once the form says something other than what it opened with`() = runTest {
        repository.stored["met"] = plan("met", "Metformin")
        val editor = editor(editId = "met")
        assertThat(editor.hasChanges()).isFalse()

        editor.onNameChange("Metformin XR")
        assertThat(editor.hasChanges()).isTrue()
        editor.onNameChange("Metformin")
        assertThat(editor.hasChanges()).isFalse()
        editor.update { it.copy(note = "With food") }
        editor.save()
        assertThat(editor.hasChanges()).isFalse()
    }

    @Test
    fun `each kind of schedule is saved as its rule, with its numbers read as typed`() = runTest {
        fun saved(change: (MedicationEditorUiState) -> MedicationEditorUiState) = editor().let { editor ->
            editor.update { change(it.copy(name = "X")) }
            editor.save()
            repository.stored.getValue("new-id").versions.single()
        }

        assertThat(saved { it.copy(kind = ScheduleKind.WEEKDAYS, days = setOf(DayOfWeek.MONDAY)) }.rule).isEqualTo(ScheduleRule.Weekdays(setOf(DayOfWeek.MONDAY)))
        assertThat(saved { it.copy(kind = ScheduleKind.EVERY_N_DAYS, interval = " 3 ") }.rule).isEqualTo(ScheduleRule.EveryNDays(3, Today))
        assertThat(saved { it.copy(kind = ScheduleKind.CYCLIC, daysOn = "21", daysOff = "7", anchor = Today.minusDays(3)) }.rule)
            .isEqualTo(ScheduleRule.Cyclic(21, 7, Today.minusDays(3)))
        val asNeeded = saved { it.copy(kind = ScheduleKind.AS_NEEDED, asNeededQuantity = "2") }
        assertThat(asNeeded.rule).isEqualTo(ScheduleRule.AsNeeded)
        assertThat(asNeeded.times).isEmpty()
        assertThat(asNeeded.asNeededQuantity).isEqualTo(2.0)
    }

    @Test
    fun `an edit opens with what is stored, and a change to the name alone starts no new schedule`() = runTest {
        repository.stored["met"] = plan("met", "Metformin", ScheduleRule.Cyclic(21, 7, Today.minusDays(9)), at("08:00", 1.5))
        val editor = editor("met")
        val opened = editor.uiState.value

        editor.update { it.copy(name = "Metformin XR") }
        editor.save()

        assertThat(opened.isEdit).isTrue()
        assertThat(listOf(opened.kind.name, opened.daysOn, opened.daysOff, opened.times.single().quantity)).containsExactly("CYCLIC", "21", "7", "1.5").inOrder()
        assertThat(opened.anchor).isEqualTo(Today.minusDays(9))
        val saved = repository.stored.getValue("met")
        assertThat(saved.medication.name).isEqualTo("Metformin XR")
        assertThat(saved.medication.createdAt).isEqualTo(MedicationTestData.Created)
        assertThat(saved.medication.updatedAt).isEqualTo(Now.toInstant())
        assertThat(saved.versions).isEqualTo(repository.stored.getValue("met").versions)
        assertThat(saved.versions).hasSize(1)
    }

    @Test
    fun `nutrients are typed as the label prints them, a blank one is dropped, and an edit opens with them`() = runTest {
        val editor = editor()
        editor.update { it.copy(name = "Vitamin D3") }
        editor.addNutrient(NutritionNutrient.VITAMIN_D)
        editor.addNutrient(NutritionNutrient.CALCIUM)
        editor.addNutrient(NutritionNutrient.IRON)
        editor.addNutrient(NutritionNutrient.VITAMIN_D)
        editor.setNutrientAmount(NutritionNutrient.VITAMIN_D, "25")
        editor.setNutrientAmount(NutritionNutrient.CALCIUM, "120,5")
        editor.removeNutrient(NutritionNutrient.IRON)
        editor.addNutrient(NutritionNutrient.ZINC)

        editor.save()
        val reopened = editor("new-id").uiState.value

        assertThat(repository.stored.getValue("new-id").medication.nutrients)
            .containsExactly(NutritionNutrient.VITAMIN_D, 0.000025, NutritionNutrient.CALCIUM, 0.1205)
        assertThat(reopened.nutrientRows.map { it.nutrient to it.amountText })
            .containsExactly(NutritionNutrient.VITAMIN_D to "25", NutritionNutrient.CALCIUM to "120.5").inOrder()
    }

    @Test
    fun `vitamin D can be typed in IU, as its label prints it, and is kept as its weight`() = runTest {
        val editor = editor()
        editor.update { it.copy(name = "Vitamin D3") }
        editor.addNutrient(NutritionNutrient.VITAMIN_D)
        editor.setNutrientAmount(NutritionNutrient.VITAMIN_D, "1000")
        editor.setNutrientUnit(NutritionNutrient.VITAMIN_D, true)

        editor.save()

        assertThat(repository.stored.getValue("new-id").medication.nutrients).containsExactly(NutritionNutrient.VITAMIN_D, 0.000025)
    }

    @Test
    fun `a nutrient amount that is not a number above zero refuses the save and says why`() = runTest {
        val editor = editor()
        editor.update { it.copy(name = "Vitamin D3") }
        editor.addNutrient(NutritionNutrient.VITAMIN_D)
        editor.setNutrientAmount(NutritionNutrient.VITAMIN_D, "0")

        editor.save()

        assertThat(editor.uiState.value.problems).containsExactly(MedicationProblem.NUTRIENT_AMOUNT)
        assertThat(repository.stored).isEmpty()
    }

    @Test
    fun `a supply is counted from the save, left blank it is not, and a number it cannot be refuses the save`() = runTest {
        val editor = editor()
        editor.update { it.copy(name = "Metformin", supplyLeft = "-2") }
        editor.save()
        val refused = editor.uiState.value.problems

        editor.update { it.copy(supplyLeft = "28", supplyRemindAt = "5") }
        editor.save()
        val counted = repository.stored.getValue("new-id").medication.supply
        val blank = editor()
        blank.update { it.copy(name = "Metformin") }
        blank.save()

        assertThat(refused).containsExactly(MedicationProblem.SUPPLY_AMOUNT)
        assertThat(counted).isEqualTo(MedicationSupply(28.0, Now.toInstant(), remindAt = 5.0))
        assertThat(repository.stored.getValue("new-id").medication.supply).isNull()
    }

    @Test
    fun `an edit opens with what is left now, keeps the count when it is not touched, and starts another when it is`() = runTest {
        val supply = MedicationSupply(28.0, Now.minusDays(2).toInstant(), remindAt = 7.0)
        repository.stored["met"] = plan("met", "Metformin").let { it.copy(medication = it.medication.copy(supply = supply)) }
        repository.log(DoseLog("met", "2026-03-10T08:00", Now.toLocalDate(), DoseStatus.TAKEN, Now.toInstant(), quantity = 1.5, takenAt = Now.minusHours(2).toInstant()))

        val untouched = editor("met")
        val opened = untouched.uiState.value.supplyLeft
        untouched.update { it.copy(note = "With food", supplyRemindAt = "10") }
        untouched.save()
        val afterUntouched = repository.stored.getValue("met").medication.supply
        val recounted = editor("met")
        recounted.update { it.copy(supplyLeft = "20") }
        recounted.save()
        val afterRecount = repository.stored.getValue("met").medication.supply
        val stopped = editor("met")
        stopped.update { it.copy(supplyLeft = "") }
        stopped.save()

        assertThat(opened).isEqualTo("26.5")
        assertThat(afterUntouched).isEqualTo(supply.copy(remindAt = 10.0))
        assertThat(afterRecount).isEqualTo(MedicationSupply(20.0, Now.toInstant(), remindAt = 10.0))
        assertThat(repository.stored.getValue("met").medication.supply).isNull()
    }

    @Test
    fun `an edit of the times ends the schedule in force at the next minute and opens a new one`() = runTest {
        repository.stored["met"] = plan("met", "Metformin")
        val editor = editor("met")

        editor.update { it.copy(times = listOf(EditorDoseTime(LocalTime.of(9, 0), "1"))) }
        editor.save()

        val versions = repository.stored.getValue("met").versions
        assertThat(versions.map { it.effectiveTo }).containsExactly(LocalDateTime.of(2026, 3, 10, 10, 16), null).inOrder()
        assertThat(versions.last().effectiveFrom).isEqualTo(LocalDateTime.of(2026, 3, 10, 10, 16))
        assertThat(versions.first().times).containsExactly(at("08:00"), at("20:00")).inOrder()
        assertThat(versions.last().times).containsExactly(at("09:00"))
    }

    @Test
    fun `an archived medication shows the schedule it last had and saves without one in force`() = runTest {
        repository.stored["met"] = plan("met", "Metformin").archived(Now.toLocalDateTime().minusDays(2), Now.toInstant())
        val editor = editor("met")

        editor.update { it.copy(note = "Stopped by the doctor", times = emptyList()) }
        editor.save()

        assertThat(editor.uiState.value.scheduleLocked).isTrue()
        assertThat(editor.uiState.value.saved).isTrue()
        val saved = repository.stored.getValue("met")
        assertThat(saved.medication.note).isEqualTo("Stopped by the doctor")
        assertThat(saved.current).isNull()
        assertThat(saved.versions).hasSize(1)
    }

    @Test
    fun `a name is offered from every country's medicines, the phone's first, with who published them`() = runTest {
        val spanish = editor()
        val british = editor(deviceCountry = "gb")

        spanish.onNameChange("ibu")
        british.onNameChange("ibu")

        assertThat(spanish.uiState.value.suggestions.map { it.name }).containsExactly("Ibuprofeno Cinfa", "Jarabe", "Nurofen").inOrder()
        assertThat(spanish.uiState.value.catalogSources.map { it.name }).containsExactly("A register")
        // Northern Ireland's medicines are the ones a phone set to the United Kingdom has nearby.
        assertThat(british.uiState.value.suggestions.map { it.name }).containsExactly("Nurofen", "Ibuprofeno Cinfa", "Jarabe").inOrder()
    }

    @Test
    fun `a colour is saved with the medication and shows again when it is edited`() = runTest {
        val editor = editor()
        editor.update { it.copy(name = "Metformin", color = "teal") }

        editor.save()

        assertThat(repository.stored.getValue("new-id").medication.color).isEqualTo("teal")
        assertThat(editor("new-id").uiState.value.color).isEqualTo("teal")
    }

    @Test
    fun `the list of medicines is let go of when the form closes`() = runTest {
        val editor = editor()
        editor.onNameChange("ibu")

        editor.onCleared()

        assertThat(catalog.released).isEqualTo(1)
    }

    @Test
    fun `typing a name offers what the register has, and a pick takes the name, the substance, the codes and a plain strength`() = runTest {
        val editor = editor()

        editor.onNameChange("ibu")
        val offered = editor.uiState.value.suggestions
        editor.pick(offered.first())
        editor.save()

        assertThat(offered.map { it.name }).containsExactly("Ibuprofeno Cinfa", "Jarabe", "Nurofen").inOrder()
        assertThat(editor.uiState.value.suggestions).isEmpty()
        val saved = repository.stored.getValue("new-id").medication
        assertThat(saved.name).isEqualTo("Ibuprofeno Cinfa")
        assertThat(saved.activeIngredient).isEqualTo("Ibuprofen")
        assertThat(saved.codings).containsExactly(MedicationCoding("http://www.whocc.no/atc", "M01AE01"), MedicationCoding(null, "664847")).inOrder()
        assertThat(saved.strength).isEqualTo(MedicationStrength(600.0, "mg"))
    }

    @Test
    fun `a strength the register does not give as a number and a unit is left for the user, and a retyped name drops what a pick brought`() = runTest {
        val editor = editor()
        editor.update { it.copy(strength = "5", strengthUnit = "ml") }
        editor.onNameChange("jar")

        editor.pick(editor.uiState.value.suggestions.single())
        val picked = editor.uiState.value
        editor.onNameChange("Jarabe casero")

        assertThat(listOf(picked.strength, picked.strengthUnit, picked.activeIngredient)).containsExactly("5", "ml", "Ibuprofen").inOrder()
        assertThat(editor.uiState.value.activeIngredient).isEmpty()
        assertThat(editor.uiState.value.codings).isEmpty()
        assertThat(editor.uiState.value.name).isEqualTo("Jarabe casero")
    }

    @Test
    fun `a name no register has is offered nothing, and what a stored medication carries survives a typo fixed`() = runTest {
        repository.stored["met"] = plan("met", "Metformin").let {
            it.copy(medication = it.medication.copy(activeIngredient = "Metformin hydrochloride", codings = listOf(MedicationCoding(null, "655292"))))
        }
        val editor = editor("met")

        editor.onNameChange("Metformina")
        editor.save()

        assertThat(editor.uiState.value.suggestions).isEmpty()
        val saved = repository.stored.getValue("met").medication
        assertThat(saved.name).isEqualTo("Metformina")
        assertThat(saved.activeIngredient).isEqualTo("Metformin hydrochloride")
        assertThat(saved.codings).containsExactly(MedicationCoding(null, "655292"))
    }

    @Test
    fun `adding a time offers the hour after the last, and the last one cannot be taken for another`() = runTest {
        val editor = editor()

        editor.addTime()
        editor.addTime()
        editor.removeTime(1)

        assertThat(editor.uiState.value.times.map { it.time }).containsExactly(LocalTime.of(8, 0), LocalTime.of(10, 0)).inOrder()
    }

    @Test
    fun `an id that names nothing is not found, and a failed save keeps the form and says why`() = runTest {
        assertThat(editor("gone").uiState.value.error).isEqualTo(ScreenError.NotFound)

        val editor = editor()
        editor.update { it.copy(name = "Metformin") }
        repository.failure = IllegalStateException("disk")
        editor.save()

        assertThat(editor.uiState.value.saved).isFalse()
        assertThat(editor.uiState.value.isSaving).isFalse()
        assertThat(editor.uiState.value.error).isNotNull()
        assertThat(editor.uiState.value.name).isEqualTo("Metformin")
    }
}
