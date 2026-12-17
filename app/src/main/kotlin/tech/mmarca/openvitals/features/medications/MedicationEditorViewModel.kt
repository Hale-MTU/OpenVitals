package tech.mmarca.openvitals.features.medications

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.inject.Inject
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.data.repository.contract.suppliesLeft
import tech.mmarca.openvitals.domain.medical.FhirSourceGrouper
import tech.mmarca.openvitals.domain.medical.FhirSummaries
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualMedicationIngredients
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medical.MedicalRecordRows
import tech.mmarca.openvitals.domain.medical.SummaryValue
import tech.mmarca.openvitals.domain.medical.obj
import tech.mmarca.openvitals.domain.medical.string
import tech.mmarca.openvitals.domain.medication.DoseTime
import tech.mmarca.openvitals.domain.medication.EmptyMedicineCatalog
import tech.mmarca.openvitals.domain.medication.Medication
import tech.mmarca.openvitals.domain.medication.MedicationCoding
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationOrigin
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.MedicationProblem
import tech.mmarca.openvitals.domain.medication.MedicationRecordPrefill
import tech.mmarca.openvitals.domain.medication.MedicationStrength
import tech.mmarca.openvitals.domain.medication.MedicationSupply
import tech.mmarca.openvitals.domain.medication.MedicineCatalog
import tech.mmarca.openvitals.domain.medication.MedicineCatalogSource
import tech.mmarca.openvitals.domain.medication.MedicineSuggestion
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.ScheduleVersion
import tech.mmarca.openvitals.domain.medication.SupplyLeft
import tech.mmarca.openvitals.domain.medication.firstSchedule
import tech.mmarca.openvitals.domain.medication.medicationProblems
import tech.mmarca.openvitals.domain.medication.scheduleProblems
import tech.mmarca.openvitals.domain.medication.supplyProblems
import tech.mmarca.openvitals.domain.medication.trackingPrefill
import tech.mmarca.openvitals.domain.medication.withSchedule
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.features.manualentry.nutrition.NutrientInputRow
import tech.mmarca.openvitals.features.manualentry.nutrition.adding
import tech.mmarca.openvitals.features.manualentry.nutrition.parsedNutrientValues
import tech.mmarca.openvitals.features.manualentry.nutrition.toMedicationNutrientRows
import tech.mmarca.openvitals.features.manualentry.nutrition.withAmount
import tech.mmarca.openvitals.features.manualentry.nutrition.withInternationalUnits
import tech.mmarca.openvitals.features.manualentry.nutrition.without
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderSettings
import tech.mmarca.openvitals.navigation.MEDICATION_ID_ARG
import tech.mmarca.openvitals.navigation.MEDICATION_RECORD_ID_ARG
import tech.mmarca.openvitals.navigation.MEDICATION_RECORD_SOURCE_ARG
import tech.mmarca.openvitals.navigation.MEDICATION_RECORD_TYPE_ARG

/** The five ways a medication can be scheduled, as the editor offers them. */
enum class ScheduleKind { DAILY, WEEKDAYS, EVERY_N_DAYS, CYCLIC, AS_NEEDED }

/** One time of day in the editor, with its amount as typed. */
@Immutable
data class EditorDoseTime(val time: LocalTime, val quantity: String = "1")

/**
 * What the editor holds. Numbers are kept as typed and read when saving. [scheduleLocked] is true
 * for an archived medication: it has no schedule in force to change. [problems] are what the last
 * save was refused for.
 */
@Immutable
data class MedicationEditorUiState(
    val isLoading: Boolean = true,
    val isEdit: Boolean = false,
    val name: String = "",
    val nickname: String = "",
    val form: MedicationForm = MedicationForm.TABLET,
    val strength: String = "",
    val strengthUnit: String = "",
    val note: String = "",
    val startDate: LocalDate = LocalDate.now(),
    val endDate: LocalDate? = null,
    val kind: ScheduleKind = ScheduleKind.DAILY,
    val days: Set<DayOfWeek> = emptySet(),
    val interval: String = "2",
    val daysOn: String = "21",
    val daysOff: String = "7",
    val anchor: LocalDate = LocalDate.now(),
    val times: List<EditorDoseTime> = listOf(EditorDoseTime(LocalTime.of(8, 0))),
    val asNeededQuantity: String = "1",
    val scheduleLocked: Boolean = false,
    /** The colour that tells it from the others, by its name in the palette, or null for none. */
    val color: String? = null,
    /** What a pick from the register brought, or the stored medication had. Not shown as fields; saved with the name. */
    val activeIngredient: String = "",
    val codings: List<MedicationCoding> = emptyList(),
    /** What the registers have for the name typed, and who published them. */
    val suggestions: List<MedicineSuggestion> = emptyList(),
    val catalogSources: List<MedicineCatalogSource> = emptyList(),
    /** What one unit holds, a row per nutrient, as typed in the unit its label prints. A blank row is dropped on save. */
    val nutrientRows: List<NutrientInputRow> = emptyList(),
    /** How many units are left at home, blank when nobody counts, and the number to say they are running low at. */
    val supplyLeft: String = "",
    val supplyRemindAt: String = DefaultRemindAt,
    /** Whether this phone reminds of its doses, while medication reminders are on. Not stored with the medication. */
    val remindMe: Boolean = true,
    val problems: Set<MedicationProblem> = emptySet(),
    val isSaving: Boolean = false,
    val saved: Boolean = false,
    val error: ScreenError? = null,
)

/**
 * Adds a medication, or edits one. A new one is due from the minute after it is saved. An edit
 * that changes the schedule starts a new version from that minute and leaves the past as it was;
 * one that does not touches no schedule.
 */
@HiltViewModel
class MedicationEditorViewModel(
    private val repository: MedicationRepository,
    private val editId: String?,
    private val catalog: MedicineCatalog = EmptyMedicineCatalog,
    /** The phone's country, as a lowercase ISO code: its medicines are offered before another country's. */
    private val deviceCountry: () -> String = { Locale.getDefault().country.lowercase() },
    private val clock: () -> ZonedDateTime = ZonedDateTime::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val recordMirror: MedicationRecordMirror = NoMedicationRecordMirror,
    /** The medical record a new medication starts from, and where to read it. */
    private val trackFrom: MedicalRecordRef? = null,
    private val medicalRecords: MedicalRecordsRepository? = null,
    private val reminders: MedicationReminderSettings? = null,
) : ViewModel() {

    @Inject
    constructor(
        repository: MedicationRepository,
        catalog: MedicineCatalog,
        recordMirror: MedicationRecordMirror,
        medicalRecords: MedicalRecordsRepository,
        reminders: MedicationReminderSettings,
        savedStateHandle: SavedStateHandle,
    ) : this(
        repository,
        savedStateHandle.get<String>(MEDICATION_ID_ARG)?.takeIf { it.isNotBlank() },
        catalog,
        recordMirror = recordMirror,
        trackFrom = run {
            val source = savedStateHandle.get<String>(MEDICATION_RECORD_SOURCE_ARG)
            val type = savedStateHandle.get<String>(MEDICATION_RECORD_TYPE_ARG)
            val id = savedStateHandle.get<String>(MEDICATION_RECORD_ID_ARG)
            if (source.isNullOrBlank() || type.isNullOrBlank() || id.isNullOrBlank()) null else MedicalRecordRef(source, type, id)
        },
        medicalRecords = medicalRecords,
        reminders = reminders,
    )

    private var stored: MedicationPlan? = null
    private var search: Job? = null

    /** The form as it stood before the first change made to it: what leaving it would go back to. */
    private var opened: MedicationEditorUiState? = null

    /** The units left as the form opened with them. Left as they were, the count and the doses since stand. */
    private var openedWithLeft: String? = null

    /**
     * Set when the form started from a medical record. A record entered by hand becomes the
     * medication's own record, so the medication takes its id. A record of another source is only
     * pointed at.
     */
    private var recordId: String? = null
    private var recordOrigin: MedicationOrigin? = null

    /** True while the ingredient and the codes in the form are those of a pick made here, which a retyped name no longer matches. */
    private var pickedHere = false
    private val _uiState = MutableStateFlow(
        MedicationEditorUiState(isEdit = editId != null, startDate = clock().toLocalDate(), anchor = clock().toLocalDate()),
    )
    val uiState: StateFlow<MedicationEditorUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val id = editId
            if (id == null && trackFrom != null) {
                startFromRecord(trackFrom)
                return@launch
            }
            if (id == null) {
                _uiState.update { it.copy(isLoading = false) }
                return@launch
            }
            runCatching { repository.plan(id) }
                .mapCatching { plan -> plan to plan?.let { repository.suppliesLeft(listOf(it))[it.medication.id] } }
                .onSuccess { (plan, left) ->
                    stored = plan
                    _uiState.update { state -> plan?.let { state.filledFrom(it, left) } ?: state.copy(isLoading = false, error = ScreenError.NotFound) }
                }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    _uiState.update { it.copy(isLoading = false, error = failure.toScreenError(logTag = TAG)) }
                }
        }
    }

    /**
     * Fills the form from what [record] says. Nothing is saved: the user reads the form, sets what
     * the record did not say, and saves. A record that is already this medication's own opens it
     * for editing instead.
     */
    private suspend fun startFromRecord(record: MedicalRecordRef) {
        runCatching {
            val records = medicalRecords ?: return@runCatching null
            val read = records.readRecords(listOf(record)).firstOrNull() ?: return@runCatching null
            val kind = ManualRecordKind.of(record.resourceType, read.category)?.takeIf { it.hasDosage } ?: return@runCatching null
            val source = records.allSources().firstOrNull { it.id == record.dataSourceId }
                ?: records.ownSources().firstOrNull { it.id == record.dataSourceId }
                ?: return@runCatching null
            val enteredByHand = FhirSourceGrouper.sameBase(source.fhirBaseUri, ManualFhirWriter.SourceBaseUri) &&
                records.ownSources().any { it.id == source.id }
            if (enteredByHand && kind == ManualRecordKind.MEDICATION) {
                repository.plan(record.resourceId)?.let { return@runCatching Started.Tracked(it, repository.suppliesLeft(listOf(it))[it.medication.id]) }
                recordId = record.resourceId
            } else {
                recordOrigin = MedicationOrigin(source.fhirBaseUri, record.resourceType, record.resourceId)
            }
            val json = Json.parseToJsonElement(read.json).jsonObject
            val prefill = ManualFhirWriter.draftOf(kind, json, medication = medicationOf(records, record, json)).trackingPrefill()
            // A record that names its medication by pointing at another record has no name of its own.
            Started.New(prefill.copy(name = prefill.name.ifBlank { titleOf(records, record, read.json).orEmpty() }))
        }.onSuccess { started ->
            when (started) {
                null -> _uiState.update { it.copy(isLoading = false, error = ScreenError.NotFound) }
                is Started.Tracked -> {
                    stored = started.plan
                    _uiState.update { it.filledFrom(started.plan, started.left).copy(isEdit = true) }
                }
                is Started.New -> _uiState.update { it.filledFrom(started.prefill) }
            }
        }.onFailure { failure ->
            if (failure is CancellationException) throw failure
            _uiState.update { it.copy(isLoading = false, error = failure.toScreenError(logTag = TAG)) }
        }
    }

    /**
     * The Medication [json] points at, in [record]'s source, whose ingredients say what one unit
     * holds. Only the nutrients this app writes are read from it.
     */
    private suspend fun medicationOf(records: MedicalRecordsRepository, record: MedicalRecordRef, json: JsonObject): JsonObject? {
        val target = MedicalRecordRows.refOf(record.dataSourceId, json.obj("medicationReference")?.string("reference"))
            ?.takeIf { it.resourceType == ManualMedicationIngredients.ResourceType } ?: return null
        val read = runCatching { records.readRecords(listOf(target)) }.getOrElse { if (it is CancellationException) throw it else emptyList() }
        return read.firstOrNull()?.let { runCatching { Json.parseToJsonElement(it.json).jsonObject }.getOrNull() }
    }

    private suspend fun titleOf(records: MedicalRecordsRepository, record: MedicalRecordRef, json: String): String? {
        val summary = FhirSummaries.summarize(json)
        val pointer = summary.title as? SummaryValue.Reference ?: return summary.titleText
        val target = MedicalRecordRows.refOf(record.dataSourceId, pointer.reference)
        val named = target?.let { runCatching { records.readRecords(listOf(it)) }.getOrElse { if (it is CancellationException) throw it else emptyList() } }
        return named?.firstOrNull()?.let { FhirSummaries.summarize(it.json).titleText } ?: pointer.display
    }

    private sealed interface Started {
        data class Tracked(val plan: MedicationPlan, val left: SupplyLeft?) : Started

        data class New(val prefill: MedicationRecordPrefill) : Started
    }

    /** The form with what the record said. What it did not say stays as a new medication's form has it. */
    private fun MedicationEditorUiState.filledFrom(prefill: MedicationRecordPrefill): MedicationEditorUiState = copy(
        isLoading = false,
        name = prefill.name,
        strength = prefill.strength?.value?.asTyped().orEmpty(),
        strengthUnit = prefill.strength?.unit.orEmpty(),
        note = prefill.note,
        codings = listOfNotNull(prefill.coding),
        startDate = prefill.startDate ?: startDate,
        endDate = prefill.endDate,
        kind = when {
            prefill.asNeeded -> ScheduleKind.AS_NEEDED
            prefill.days.isNotEmpty() -> ScheduleKind.WEEKDAYS
            prefill.everyDays != null -> ScheduleKind.EVERY_N_DAYS
            else -> kind
        },
        days = prefill.days.ifEmpty { days },
        interval = prefill.everyDays?.toString() ?: interval,
        anchor = prefill.startDate ?: anchor,
        times = prefill.times.takeIf { it.isNotEmpty() }?.map { EditorDoseTime(it) } ?: times,
        nutrientRows = prefill.nutrients.toMedicationNutrientRows(),
    )

    /**
     * The name as typed. Every register is asked for what matches, the phone's country first. An
     * ingredient and codes that came from a pick belonged to the name picked, so typing another
     * name drops them.
     */
    fun onNameChange(name: String) {
        val dropPick = pickedHere
        pickedHere = false
        update { if (dropPick) it.copy(name = name, activeIngredient = "", codings = emptyList()) else it.copy(name = name) }
        search?.cancel()
        search = viewModelScope.launch {
            val found = runCatching { catalog.suggest(name, deviceCountry()) }.getOrElse { if (it is CancellationException) throw it else emptyList() }
            val sources = runCatching { catalog.sourcesOf(found) }.getOrElse { if (it is CancellationException) throw it else emptyList() }
            _uiState.update { it.copy(suggestions = found, catalogSources = sources) }
        }
    }

    /** Takes the register's name, its active substance and its codes. A strength it gives as a number and a unit fills those fields. */
    fun pick(suggestion: MedicineSuggestion) {
        search?.cancel()
        pickedHere = true
        val strength = suggestion.strength?.let(StrengthPattern::matchEntire)
        update { state ->
            state.copy(
                name = suggestion.name,
                activeIngredient = suggestion.activeIngredient.orEmpty(),
                codings = listOfNotNull(
                    suggestion.atcCode?.let { MedicationCoding(AtcSystem, it) },
                    suggestion.nationalCode?.let { MedicationCoding(null, it) },
                ),
                strength = strength?.groupValues?.get(1) ?: state.strength,
                strengthUnit = strength?.groupValues?.get(2) ?: state.strengthUnit,
                suggestions = emptyList(),
            )
        }
    }

    /** The list of every register is some megabytes, and nothing needs it once the form is closed. */
    public override fun onCleared() {
        catalog.release()
    }

    /**
     * A change to a field. What an earlier save was refused for is cleared for the fields it
     * touched: the others still say what is wrong with them.
     */
    fun update(change: (MedicationEditorUiState) -> MedicationEditorUiState) {
        if (opened == null) opened = _uiState.value
        _uiState.update { before ->
            val after = change(before)
            after.copy(problems = before.problems.filterNot { it.touchedBy(before, after) }.toSet(), error = null)
        }
    }

    /** Whether the form says something other than what it opened with, so leaving it would lose that. */
    fun hasChanges(state: MedicationEditorUiState = _uiState.value): Boolean =
        !state.saved && opened?.let { it.fields() != state.fields() } == true

    fun addTime() = update { state ->
        val last = state.times.maxOfOrNull { it.time } ?: LocalTime.of(7, 0)
        state.copy(times = state.times + EditorDoseTime(last.plusHours(1).truncatedTo(ChronoUnit.HOURS), state.times.lastOrNull()?.quantity ?: "1"))
    }

    fun removeTime(index: Int) = update { state -> state.copy(times = state.times.filterIndexed { at, _ -> at != index }) }

    /** A row for [nutrient], last, with no amount yet. One already there is left as it is. */
    fun addNutrient(nutrient: NutritionNutrient) = update { it.copy(nutrientRows = it.nutrientRows.adding(nutrient)) }

    fun setNutrientAmount(nutrient: NutritionNutrient, amount: String) = update { it.copy(nutrientRows = it.nutrientRows.withAmount(nutrient, amount)) }

    fun removeNutrient(nutrient: NutritionNutrient) = update { it.copy(nutrientRows = it.nutrientRows.without(nutrient)) }

    /** Whether [nutrient]'s amount is typed in IU, as a vitamin D label may print it. The text typed stays. */
    fun setNutrientUnit(nutrient: NutritionNutrient, inInternationalUnits: Boolean) =
        update { it.copy(nutrientRows = it.nutrientRows.withInternationalUnits(nutrient, inInternationalUnits)) }

    fun save() {
        val state = _uiState.value
        if (state.isSaving || state.isLoading) return
        val now = clock()
        val rule = state.rule()
        val times = if (rule == ScheduleRule.AsNeeded) emptyList() else state.times.map { DoseTime(it.time.truncatedTo(ChronoUnit.MINUTES), it.quantity.toAmount()) }
        val asNeededQuantity = state.asNeededQuantity.takeIf { rule == ScheduleRule.AsNeeded && it.isNotBlank() }?.toAmount()
        val strength = state.strength.takeIf { it.isNotBlank() }?.toAmount()
        val nutrients = state.nutrientRows.parsedNutrientValues()
        val supplyLeft = state.supplyLeft.takeIf { it.isNotBlank() }?.toAmount()
        val supplyRemindAt = state.supplyRemindAt.takeIf { it.isNotBlank() }?.toAmount()
        val problems = medicationProblems(state.name, state.startDate, state.endDate) +
            (if (state.scheduleLocked) emptySet() else scheduleProblems(rule, times, asNeededQuantity)) +
            (if (supplyLeft == null) emptySet() else supplyProblems(supplyLeft, supplyRemindAt)) +
            setOfNotNull(
                MedicationProblem.STRENGTH_NOT_POSITIVE.takeIf { state.strength.isNotBlank() && !(strength != null && strength > 0.0) },
                MedicationProblem.NUTRIENT_AMOUNT.takeIf { nutrients == null },
            )
        if (problems.isNotEmpty()) {
            _uiState.update { it.copy(problems = problems) }
            return
        }
        val before = stored
        val base = before?.medication ?: Medication(
            id = recordId ?: newId(),
            name = "",
            startDate = state.startDate,
            createdAt = now.toInstant(),
            updatedAt = now.toInstant(),
            origin = recordOrigin,
        )
        val medication = base.copy(
            name = state.name.trim(),
            nickname = state.nickname.trim().takeIf { it.isNotEmpty() },
            form = state.form,
            strength = strength?.let { MedicationStrength(it, state.strengthUnit.trim()) },
            note = state.note.trim(),
            color = state.color,
            activeIngredient = state.activeIngredient.trim().takeIf { it.isNotEmpty() },
            codings = state.codings,
            startDate = state.startDate,
            endDate = state.endDate,
            nutrients = nutrients.orEmpty(),
            supply = supplyLeft?.let { left ->
                val counted = base.supply?.takeIf { state.supplyLeft == openedWithLeft } ?: MedicationSupply(left, now.toInstant().truncatedTo(ChronoUnit.MILLIS))
                counted.copy(remindAt = supplyRemindAt)
            },
            updatedAt = now.toInstant(),
        )
        val plan = when {
            before == null -> MedicationPlan(medication, listOf(firstSchedule(state.startDate, rule, times, now.toLocalDateTime(), asNeededQuantity)))
            state.scheduleLocked || before.current.says(rule, times, asNeededQuantity) -> before.copy(medication = medication)
            else -> before.copy(medication = medication).withSchedule(rule, times, now.toLocalDateTime(), now.toInstant(), asNeededQuantity)
        }
        _uiState.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            runCatching { repository.save(plan) }
                .onSuccess {
                    // The reminders switch is this phone's own, kept apart from the medication.
                    if (state.kind != ScheduleKind.AS_NEEDED) reminders?.setMedicationReminders(plan.medication.id, state.remindMe)
                    // The medication is saved. Its record in medical records follows, and this screen does not wait for it.
                    recordMirror.request(plan.medication.id)
                    _uiState.update { it.copy(isSaving = false, saved = true) }
                }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    _uiState.update { it.copy(isSaving = false, error = failure.toScreenError(logTag = TAG)) }
                }
        }
    }

    private fun MedicationEditorUiState.filledFrom(plan: MedicationPlan, left: SupplyLeft?): MedicationEditorUiState {
        val medication = plan.medication
        openedWithLeft = left?.units?.asTyped()
        // An archived medication shows the schedule it last had, which taking it up again brings back.
        val version = plan.current ?: plan.versions.maxByOrNull { it.effectiveFrom }
        val rule = version?.rule
        return copy(
            isLoading = false,
            remindMe = reminders?.mutedMedications()?.contains(medication.id) != true,
            name = medication.name,
            nickname = medication.nickname.orEmpty(),
            form = medication.form,
            strength = medication.strength?.value?.asTyped().orEmpty(),
            strengthUnit = medication.strength?.unit.orEmpty(),
            note = medication.note,
            color = medication.color,
            activeIngredient = medication.activeIngredient.orEmpty(),
            codings = medication.codings,
            startDate = medication.startDate,
            endDate = medication.endDate,
            kind = when (rule) {
                is ScheduleRule.Weekdays -> ScheduleKind.WEEKDAYS
                is ScheduleRule.EveryNDays -> ScheduleKind.EVERY_N_DAYS
                is ScheduleRule.Cyclic -> ScheduleKind.CYCLIC
                ScheduleRule.AsNeeded -> ScheduleKind.AS_NEEDED
                ScheduleRule.Daily, null -> ScheduleKind.DAILY
            },
            days = (rule as? ScheduleRule.Weekdays)?.days ?: days,
            interval = (rule as? ScheduleRule.EveryNDays)?.interval?.toString() ?: interval,
            daysOn = (rule as? ScheduleRule.Cyclic)?.daysOn?.toString() ?: daysOn,
            daysOff = (rule as? ScheduleRule.Cyclic)?.daysOff?.toString() ?: daysOff,
            anchor = (rule as? ScheduleRule.EveryNDays)?.anchor ?: (rule as? ScheduleRule.Cyclic)?.anchor ?: anchor,
            times = version?.times?.takeIf { it.isNotEmpty() }?.map { EditorDoseTime(it.time, it.quantity.asTyped()) } ?: times,
            asNeededQuantity = version?.asNeededQuantity?.asTyped() ?: asNeededQuantity,
            scheduleLocked = plan.current == null,
            nutrientRows = medication.nutrients.toMedicationNutrientRows(),
            supplyLeft = openedWithLeft.orEmpty(),
            supplyRemindAt = medication.supply?.let { it.remindAt?.asTyped().orEmpty() } ?: supplyRemindAt,
        )
    }

    private fun MedicationEditorUiState.rule(): ScheduleRule = when (kind) {
        ScheduleKind.DAILY -> ScheduleRule.Daily
        ScheduleKind.WEEKDAYS -> ScheduleRule.Weekdays(days)
        ScheduleKind.EVERY_N_DAYS -> ScheduleRule.EveryNDays(interval.trim().toIntOrNull() ?: 0, anchor)
        ScheduleKind.CYCLIC -> ScheduleRule.Cyclic(daysOn.trim().toIntOrNull() ?: 0, daysOff.trim().toIntOrNull() ?: 0, anchor)
        ScheduleKind.AS_NEEDED -> ScheduleRule.AsNeeded
    }

    /** Whether the schedule in force already says this, so a save of other fields starts no new version. */
    private fun ScheduleVersion?.says(rule: ScheduleRule, times: List<DoseTime>, asNeededQuantity: Double?): Boolean =
        this != null && this.rule == rule && this.times == times.sortedBy { it.time } && this.asNeededQuantity == asNeededQuantity

    private companion object {
        const val TAG = "MedicationEditor"
        const val AtcSystem = "http://www.whocc.no/atc"

        /** "500 mg": a number, then a unit. Anything else, such as "500 mg/5 ml", is left for the user to type. */
        val StrengthPattern = Regex("""(\d+(?:[.,]\d+)?)\s*([\p{L}%µ]+)""")
    }
}

/** What a supply is offered to be called low at: a week of one a day. */
private const val DefaultRemindAt = "7"

/** A number as typed, with a comma or a point. What is not a number reads as one no amount can be. */
internal fun String.toAmount(): Double = trim().replace(',', '.').toDoubleOrNull() ?: Double.NaN

/** A stored number as a person would type it: 2, not 2.0. */
internal fun Double.asTyped(): String = if (this == Math.rint(this) && !isInfinite()) toLong().toString() else toString()

/** What the user typed or chose, without what the screen says about it. */
private fun MedicationEditorUiState.fields(): MedicationEditorUiState =
    copy(suggestions = emptyList(), catalogSources = emptyList(), problems = emptySet(), isSaving = false, saved = false, error = null)

/** Whether a change from [before] to [after] was to the field [this] is about. */
private fun MedicationProblem.touchedBy(before: MedicationEditorUiState, after: MedicationEditorUiState): Boolean {
    val scheduleChanged = before.kind != after.kind
    return when (this) {
        MedicationProblem.NAME_MISSING -> before.name != after.name
        MedicationProblem.END_BEFORE_START -> before.startDate != after.startDate || before.endDate != after.endDate
        MedicationProblem.NO_TIMES, MedicationProblem.DUPLICATE_TIME -> scheduleChanged || before.times != after.times
        MedicationProblem.QUANTITY_NOT_POSITIVE ->
            scheduleChanged || before.times != after.times || before.asNeededQuantity != after.asNeededQuantity
        MedicationProblem.NO_DAYS -> scheduleChanged || before.days != after.days
        MedicationProblem.INTERVAL_OUT_OF_RANGE -> scheduleChanged || before.interval != after.interval
        MedicationProblem.CYCLE_OUT_OF_RANGE -> scheduleChanged || before.daysOn != after.daysOn || before.daysOff != after.daysOff
        MedicationProblem.NUTRIENT_AMOUNT -> before.nutrientRows != after.nutrientRows
        MedicationProblem.SUPPLY_AMOUNT -> before.supplyLeft != after.supplyLeft || before.supplyRemindAt != after.supplyRemindAt
        MedicationProblem.STRENGTH_NOT_POSITIVE -> before.strength != after.strength
    }
}
