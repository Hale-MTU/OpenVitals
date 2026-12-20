package tech.mmarca.openvitals.features.medications

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsPreferences
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.data.repository.contract.NutritionRepository
import tech.mmarca.openvitals.data.repository.contract.suppliesLeft
import tech.mmarca.openvitals.domain.medication.DoseSlot
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.MedicationStrength
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.SupplyLeft
import tech.mmarca.openvitals.domain.medication.archived
import tech.mmarca.openvitals.domain.medication.dayDoses
import tech.mmarca.openvitals.domain.medication.doseCounts
import tech.mmarca.openvitals.domain.medication.nextOccurrenceAfter
import tech.mmarca.openvitals.domain.medication.refilled
import tech.mmarca.openvitals.domain.medication.supplyLastsUntil
import tech.mmarca.openvitals.domain.medication.unarchived
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.usecase.MedicationRecordState
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderSettings
import tech.mmarca.openvitals.navigation.MEDICATION_ID_ARG

/**
 * One medication. [schedule] is the one in force, or for an archived medication the one it last
 * had. [recent] counts its doses over the last [MedicationDetailViewModel.RecentDays] days.
 * [deleted] is true once it is gone, so the screen can close. [record] is where it stands in
 * medical records; [recordPermissions] is what to ask for when it may not be written there, and
 * [recordFirstRequestDone] whether the medical area has asked for its permissions before.
 * [nutrients] is what one unit holds; [canWriteNutrition] is false when OpenVitals may not write
 * nutrition, so a dose taken adds nothing to it, and [nutritionPermissions] is what to ask for then.
 * [supply] is what is left of it at home, null when nobody keeps count, and [supplyLastsUntil] the
 * day of the last dose that covers.
 */
@Immutable
data class MedicationDetailUiState(
    val isLoading: Boolean = true,
    val error: ScreenError? = null,
    val id: String? = null,
    val name: String = "",
    val nickname: String? = null,
    val form: MedicationForm = MedicationForm.TABLET,
    val strength: MedicationStrength? = null,
    val activeIngredient: String? = null,
    val note: String = "",
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val archived: Boolean = false,
    val schedule: ScheduleSummary = ScheduleSummary(null),
    val nextDose: DoseSlot? = null,
    val recent: PeriodCounts = PeriodCounts(),
    val deleted: Boolean = false,
    val record: MedicationRecordState = MedicationRecordState.Unknown,
    val recordPermissions: Set<String> = emptySet(),
    val recordFirstRequestDone: Boolean = false,
    val nutrients: Map<NutritionNutrient, Double> = emptyMap(),
    val canWriteNutrition: Boolean = true,
    val nutritionPermissions: Set<String> = emptySet(),
    val supply: SupplyLeft? = null,
    val supplyLastsUntil: LocalDate? = null,
    /** The number of units at which the supply is running low, when one is set. */
    val supplyRemindAt: Double? = null,
    /** The amount a dose taken as needed is offered with, for a medication taken so. */
    val asNeededQuantity: Double? = null,
    /** Whether this phone reminds of its doses: reminders are on, and this medication is not left out. Null when it has no doses due. */
    val remindersOn: Boolean? = null,
    /** Its doses of the last days, today first, each to be logged or put right from here. */
    val recentDays: List<RecentDay> = emptyList(),
    /** Its row as the day's screen has it, for a dose taken as needed logged from here. */
    val asNeeded: AsNeededRow? = null,
    /** For a medication on a schedule, a dose beside it logged from here: on today unless another day is picked, at a time and with an amount given. */
    val logAnother: AsNeededRow? = null,
)

/** One day of a medication's doses on its page. */
@Immutable
data class RecentDay(val date: LocalDate, val doses: List<MedicationDoseRow>)

@HiltViewModel
class MedicationDetailViewModel(
    private val repository: MedicationRepository,
    private val id: String?,
    private val clock: () -> ZonedDateTime = ZonedDateTime::now,
    private val recordMirror: MedicationRecordMirror = NoMedicationRecordMirror,
    private val medicalPreferences: MedicalRecordsPreferences? = null,
    private val nutrition: NutritionRepository? = null,
    private val reminders: MedicationReminderSettings? = null,
    newId: () -> String = { UUID.randomUUID().toString() },
    doseNutrition: MedicationDoseNutrition = NoMedicationDoseNutrition,
) : ViewModel() {

    @Inject
    constructor(
        repository: MedicationRepository,
        recordMirror: MedicationRecordMirror,
        medicalPreferences: MedicalRecordsPreferences,
        nutrition: NutritionRepository,
        reminders: MedicationReminderSettings,
        doseNutrition: MedicationDoseNutrition,
        savedStateHandle: SavedStateHandle,
    ) : this(
        repository,
        savedStateHandle.get<String>(MEDICATION_ID_ARG)?.takeIf { it.isNotBlank() },
        recordMirror = recordMirror,
        medicalPreferences = medicalPreferences,
        nutrition = nutrition,
        reminders = reminders,
        doseNutrition = doseNutrition,
    )

    private var stored: MedicationPlan? = null

    /** The record is looked at once when the page opens, not after every dose logged while it shows. */
    private var recordLookedAt = false

    /** Whether OpenVitals may write nutrition is asked once when the page opens, and again when it comes back from asking. */
    private var nutritionLookedAt = false
    private val _uiState = MutableStateFlow(MedicationDetailUiState(id = id))
    val uiState: StateFlow<MedicationDetailUiState> = _uiState.asStateFlow()

    /** A dose logged or put right here is written as the day's screen writes it. */
    private val actions = MedicationDoseActions(repository, viewModelScope, clock, newId, doseNutrition) { error ->
        _uiState.update { it.copy(error = error) }
    }

    init {
        // An edit made from here, and a dose logged anywhere, both show when the screen is back.
        viewModelScope.launch { repository.changes().collect { load() } }
        load()
    }

    fun load() {
        val id = id ?: run {
            _uiState.update { it.copy(isLoading = false, error = ScreenError.MissingArgument) }
            return
        }
        if (_uiState.value.deleted) return
        viewModelScope.launch {
            runCatching {
                val now = clock()
                val plan = repository.plan(id) ?: return@runCatching null
                val today = now.toLocalDate()
                val logs = repository.doses(today.minusDays(RecentDays - 1L), today)
                val recent = doseCounts(listOf(plan), logs, today.minusDays(RecentDays - 1L), today, now.toLocalDateTime()).values.fold(PeriodCounts(), PeriodCounts::plus)
                val days = dayDoses(listOf(plan), logs, today.minusDays(ListedDays - 1L), today, now.toLocalDateTime())
                val recentDays = days.toSortedMap(reverseOrder()).map { (date, doses) ->
                    RecentDay(date, doses.map { MedicationsPresentationMapper.doseRow(it, plan, date) })
                }.filter { it.doses.isNotEmpty() }
                Loaded(plan, recent, repository.suppliesLeft(listOf(plan))[id], recentDays)
            }.onSuccess { loaded ->
                if (_uiState.value.deleted) return@onSuccess
                stored = loaded?.plan
                _uiState.value = loaded?.let(::stateOf)
                    ?: MedicationDetailUiState(isLoading = false, id = id, error = ScreenError.NotFound)
                if (loaded != null && !recordLookedAt) {
                    recordLookedAt = true
                    syncRecord()
                }
                // A medication given nutrients by an edit made from here is asked about when it comes back.
                if (loaded != null && !nutritionLookedAt && loaded.plan.medication.nutrients.isNotEmpty()) {
                    nutritionLookedAt = true
                    checkNutritionAccess()
                }
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _uiState.update { it.copy(isLoading = false, error = failure.toScreenError(logTag = TAG)) }
            }
        }
    }

    fun take(dose: MedicationDoseRow) = actions.take(dose)

    fun skip(dose: MedicationDoseRow) = actions.skip(dose)

    fun undo(dose: MedicationDoseRow) = actions.undo(dose)

    fun timeNow(): LocalTime = actions.timeNow()

    fun takenAt(dose: MedicationDoseRow, time: LocalTime): ZonedDateTime? = actions.takenAt(dose, time)

    fun takeAt(dose: MedicationDoseRow, time: LocalTime, quantity: Double) = actions.takeAt(dose, time, quantity)

    /** The day a dose logged from the page opens on: today. Another can be picked in its dialog. */
    fun today(): LocalDate = clock().toLocalDate()

    /** When a dose taken at [time] on [date] would be, or null while that is still ahead. */
    fun asNeededAt(date: LocalDate, time: LocalTime): ZonedDateTime? = actions.asNeededAt(date, time)

    fun logAsNeeded(row: AsNeededRow) = actions.logAsNeeded(row, clock().toLocalDate())

    fun logAsNeededAt(row: AsNeededRow, date: LocalDate, time: LocalTime, quantity: Double) = actions.logAsNeededAt(row, date, time, quantity)

    /** Nothing more comes due. What was logged stays, and the medication can be taken up again. */
    fun archive() = change { plan, now -> plan.archived(now.toLocalDateTime(), now.toInstant()) }

    fun unarchive() = change { plan, now -> plan.unarchived(now.toLocalDateTime(), now.toInstant()) }

    /**
     * Writes the medication to medical records where the record differs, and shows where it stands.
     * Called when the page opens, after a change made here, and when access was asked for.
     */
    fun syncRecord() {
        val id = id ?: return
        viewModelScope.launch {
            val record = recordMirror.sync(id)
            _uiState.update { it.copy(record = record) }
        }
    }

    /** Asked only for a medication that holds nutrients: one that holds none writes nothing. A failed look shows no prompt. */
    fun checkNutritionAccess() {
        val nutrition = nutrition ?: return
        if (_uiState.value.nutrients.isEmpty()) return
        viewModelScope.launch {
            val allowed = runCatching { nutrition.hasNutritionWritePermission() }.getOrElse { failure ->
                if (failure is CancellationException) throw failure
                true
            }
            _uiState.update { it.copy(canWriteNutrition = allowed) }
        }
    }

    /** The medical area asks for everything once; after that a refused permission can only be turned on in settings. */
    fun onRecordAccessRequested() {
        medicalPreferences?.firstPermissionRequestDone = true
        _uiState.update { it.copy(recordFirstRequestDone = true) }
    }

    /** The medication, its schedule and every dose logged for it, and its record in medical records when the page showed one. */
    fun delete() {
        val id = id ?: return
        val mirrored = _uiState.value.record is MedicationRecordState.Mirrored
        viewModelScope.launch {
            runCatching { repository.delete(id, clock().toInstant()) }
                .onSuccess {
                    if (mirrored) recordMirror.requestRemoval(id)
                    _uiState.update { it.copy(deleted = true) }
                }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    _uiState.update { it.copy(error = failure.toScreenError(logTag = TAG)) }
                }
        }
    }

    /** A new box: [amount] units on top of what is left. Nothing else about the medication changes. */
    fun refill(amount: Double) {
        val id = id ?: return
        viewModelScope.launch {
            runCatching {
                val plan = repository.plan(id) ?: return@runCatching
                val supply = plan.medication.supply ?: return@runCatching
                val doses = repository.dosesTakenSince(supply.countedAt).filter { it.medicationId == id }
                repository.save(plan.copy(medication = plan.medication.copy(supply = supply.refilled(amount, doses), updatedAt = clock().toInstant())))
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _uiState.update { it.copy(error = failure.toScreenError(logTag = TAG)) }
            }
        }
    }

    private fun change(edit: (MedicationPlan, ZonedDateTime) -> MedicationPlan) {
        val plan = stored ?: return
        viewModelScope.launch {
            runCatching { repository.save(edit(plan, clock())) }
                // The record says whether the medication is still taken, so it follows an archive and a return.
                .onSuccess { syncRecord() }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    _uiState.update { it.copy(error = failure.toScreenError(logTag = TAG)) }
                }
        }
    }

    private class Loaded(val plan: MedicationPlan, val recent: PeriodCounts, val supply: SupplyLeft?, val recentDays: List<RecentDay>)

    private fun stateOf(loaded: Loaded): MedicationDetailUiState {
        val plan = loaded.plan
        val medication = plan.medication
        val version = plan.current ?: plan.versions.maxByOrNull { it.effectiveFrom }
        return MedicationDetailUiState(
            isLoading = false,
            id = medication.id,
            name = medication.name,
            nickname = medication.nickname,
            form = medication.form,
            strength = medication.strength,
            activeIngredient = medication.activeIngredient,
            note = medication.note,
            startDate = medication.startDate,
            endDate = medication.endDate,
            archived = medication.isArchived,
            schedule = ScheduleSummary(version?.rule, version?.times.orEmpty()),
            nextDose = plan.nextOccurrenceAfter(clock().toLocalDateTime())?.slot,
            recent = loaded.recent,
            record = _uiState.value.record,
            recordPermissions = recordMirror.writePermissions,
            recordFirstRequestDone = medicalPreferences?.firstPermissionRequestDone ?: false,
            nutrients = medication.nutrients,
            canWriteNutrition = _uiState.value.canWriteNutrition,
            nutritionPermissions = nutrition?.nutritionWritePermissions.orEmpty(),
            supply = loaded.supply,
            supplyLastsUntil = loaded.supply?.let { plan.supplyLastsUntil(it.units, clock().toLocalDateTime()) },
            supplyRemindAt = medication.supply?.remindAt,
            asNeededQuantity = version?.asNeededQuantity?.takeIf { version.rule == ScheduleRule.AsNeeded },
            remindersOn = reminders?.takeIf { version?.rule != null && version.rule != ScheduleRule.AsNeeded && !medication.isArchived }
                ?.let { it.enabled() && medication.id !in it.mutedMedications() },
            recentDays = loaded.recentDays,
            asNeeded = plan.takeIf { it.isAsNeeded && !medication.isArchived }?.let {
                AsNeededRow(
                    medicationId = medication.id,
                    name = medication.displayName,
                    form = medication.form,
                    strength = medication.strength,
                    offeredQuantity = version?.asNeededQuantity ?: 1.0,
                    color = medication.color,
                    firstDay = medication.startDate,
                    lastDay = medication.endDate,
                )
            },
            logAnother = plan.takeIf { !it.isAsNeeded && !medication.isArchived && medication.covers(clock().toLocalDate()) }
                ?.let(MedicationsPresentationMapper::loggableRow),
        )
    }

    companion object {
        /** How far back the counts on the page look. */
        const val RecentDays = 30

        /** How many days of doses the page lists, to be put right from there. */
        const val ListedDays = 7
        private const val TAG = "MedicationDetail"
    }
}
