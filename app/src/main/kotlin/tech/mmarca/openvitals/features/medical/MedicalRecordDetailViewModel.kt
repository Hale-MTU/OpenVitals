package tech.mmarca.openvitals.features.medical

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.core.performance.LoadCoordinator
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.MedicalDocumentsRepository
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.data.repository.contract.VisitReminderRepository
import tech.mmarca.openvitals.domain.medical.Dstu2ToR4
import tech.mmarca.openvitals.domain.medical.FhirDate
import tech.mmarca.openvitals.domain.medical.FhirResourceTypes
import tech.mmarca.openvitals.domain.medical.FhirSourceGrouper
import tech.mmarca.openvitals.domain.medical.FhirSummaries
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualMedicationIngredients
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medical.MedicalRecordRows
import tech.mmarca.openvitals.domain.medical.MedicalRecordSummary
import tech.mmarca.openvitals.domain.medical.SummaryField
import tech.mmarca.openvitals.domain.medical.SummaryValue
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.shc.SmartHealthCards
import tech.mmarca.openvitals.domain.model.MedicalCategory
import tech.mmarca.openvitals.domain.model.MedicalDocument
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import tech.mmarca.openvitals.navigation.MEDICAL_ID_ARG
import tech.mmarca.openvitals.navigation.MEDICAL_MANUAL_SOURCE
import tech.mmarca.openvitals.navigation.MEDICAL_SOURCE_ARG
import tech.mmarca.openvitals.navigation.MEDICAL_TYPE_ARG

/**
 * A value to show. [text] is null when it names a record this app may not read: the
 * screen then says access to [needsAccess] is needed. [caption] names a code system. [timing]
 * is how often a medication is taken, which the screen puts into words. [contact] is a way to
 * reach a doctor or a clinic, which the screen opens.
 */
data class MedicalValue(
    val text: String?,
    val caption: String? = null,
    val needsAccess: MedicalCategory? = null,
    val timing: SummaryValue.Timing? = null,
    val contact: SummaryValue.Contact? = null,
)

/** How one doctor, clinic or place a record names is reached. [name] is that record's title. */
data class MedicalContactGroup(val name: String, val contacts: List<SummaryValue.Contact>)

/** A detail row. [label] replaces the field's own label, as each part of a blood pressure reading does. */
data class MedicalDetailRow(val field: SummaryField, val value: MedicalValue, val label: String? = null)

/** [deleted] is true once the record is gone, so the screen can close. */
data class MedicalRecordDetailUiState(
    val ref: MedicalRecordRef? = null,
    val isLoading: Boolean = true,
    val error: ScreenError? = null,
    val resourceType: String = "",
    /** Where Health Connect filed the record. An Observation's kind of entry depends on it. */
    val category: MedicalCategory? = null,
    val title: MedicalValue? = null,
    val status: String? = null,
    val date: FhirDate? = null,
    val value: String? = null,
    val flag: String? = null,
    val details: List<MedicalDetailRow> = emptyList(),
    /** How each doctor, clinic and place the record names is reached, in the order it names them. */
    val contacts: List<MedicalContactGroup> = emptyList(),
    val sourceName: String? = null,
    val sourceUri: String? = null,
    val writtenByThisApp: Boolean = false,
    val rawJson: String = "",
    val deleted: Boolean = false,
    val deleteError: ScreenError? = null,
    /** The kept file this record came from, when there is one. */
    val document: MedicalDocument? = null,
    /** The record came from a SMART Health Card whose signature was not checked. */
    val unverifiedCard: Boolean = false,
    /** OpenVitals converted the record from FHIR DSTU2, which Health Connect does not store. */
    val convertedFromDstu2: Boolean = false,
    /** A medication or a prescription: a record the medication tracker can start from. */
    val isMedication: Boolean = false,
    /** The tracked medication this record belongs to, when there is one. Its page is then the place to edit it. */
    val trackedMedicationId: String? = null,
    /** What the app keeps for a visit: the reminder to book it and how often it repeats, when it has either. */
    val reminder: VisitReminder? = null,
) {
    /** A visit typed in this app, planned or not: a follow-up can be planned from it, counted from its day. */
    val canPlanFollowUp: Boolean
        get() = typedHere && resourceType == ManualRecordKind.VISIT.resourceType

    /** A reminder only means something while the visit is still ahead. */
    val showsReminder: Boolean
        get() = reminder?.hasReminder == true && status in ManualRecordKind.VISIT.futureStatuses

    /** A record entered in this app's own forms, which they can edit. */
    val typedHere: Boolean get() = writtenByThisApp && sourceUri == ManualFhirWriter.SourceBaseUri
}

/** One record: its curated fields, where it came from, and its raw FHIR. Nothing is computed from it. */
@HiltViewModel
class MedicalRecordDetailViewModel(
    private val repository: MedicalRecordsRepository,
    private val dispatchers: DispatcherProvider,
    private val ref: MedicalRecordRef?,
    private val documents: MedicalDocumentsRepository? = null,
    private val medications: MedicationRepository? = null,
    private val reminders: VisitReminderRepository? = null,
) : ViewModel() {

    @Inject
    constructor(
        repository: MedicalRecordsRepository,
        dispatchers: DispatcherProvider,
        savedStateHandle: SavedStateHandle,
        documents: MedicalDocumentsRepository,
        medications: MedicationRepository,
        reminders: VisitReminderRepository,
    ) : this(
        repository = repository,
        dispatchers = dispatchers,
        documents = documents,
        medications = medications,
        reminders = reminders,
        ref = run {
            val source = savedStateHandle.get<String>(MEDICAL_SOURCE_ARG)
            val type = savedStateHandle.get<String>(MEDICAL_TYPE_ARG)
            val id = savedStateHandle.get<String>(MEDICAL_ID_ARG)
            if (source.isNullOrBlank() || type.isNullOrBlank() || id.isNullOrBlank()) null else MedicalRecordRef(source, type, id)
        },
    )

    private val _uiState = MutableStateFlow(MedicalRecordDetailUiState(ref = ref, resourceType = ref?.resourceType.orEmpty()))
    val uiState: StateFlow<MedicalRecordDetailUiState> = _uiState.asStateFlow()
    private val loadCoordinator = LoadCoordinator()

    init {
        load()
    }

    fun load() {
        val ref = ref ?: run {
            _uiState.update { it.copy(isLoading = false, error = ScreenError.MissingArgument) }
            return
        }
        loadCoordinator.launch(viewModelScope) load@{
            _uiState.update { it.copy(isLoading = true, error = null) }
            runCatching { target(ref)?.let { build(it) } ?: notFound(ref) }
                .onSuccess { state ->
                    if (isCurrent) _uiState.value = state
                }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    if (isCurrent) _uiState.update { it.copy(isLoading = false, error = failure.toScreenError(logTag = TAG)) }
                }
        }
    }

    /** Reads the record again without a loading screen, as after an edit. A failed read keeps what shows. */
    fun refresh() {
        val ref = ref ?: return
        val current = _uiState.value
        if (current.isLoading || current.error != null || current.deleted) return
        loadCoordinator.launch(viewModelScope) refresh@{
            val fresh = runCatching { target(ref)?.let { build(it) } }.getOrElse { if (it is CancellationException) throw it else null }
                ?: return@refresh
            if (isCurrent) _uiState.value = fresh
        }
    }

    /** Only this app's records offer it: Health Connect refuses to delete another app's. */
    fun delete() {
        // The ref the record was read with: a link from a reminder names the manual source by a placeholder.
        val ref = _uiState.value.ref ?: return
        viewModelScope.launch {
            runCatching {
                // A medication's own Medication, the one with its id that holds its nutrients, goes with it.
                repository.delete(listOf(ref) + ownMedicationOf(ref))
                // A deleted visit takes its reminder with it.
                if (ref.resourceType == ManualRecordKind.VISIT.resourceType) reminders?.remove(ref.resourceId, Instant.now())
            }
                .onSuccess { _uiState.update { it.copy(deleted = true) } }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    _uiState.update { it.copy(deleteError = failure.toScreenError(logTag = TAG)) }
                }
        }
    }

    suspend fun documentFile(): File? = _uiState.value.document?.let { documents?.file(it.id) }

    fun consumeDeleteError() {
        _uiState.update { it.copy(deleteError = null) }
    }

    /**
     * Where [ref] is on this phone. A link from a reminder names the manual source by
     * [MEDICAL_MANUAL_SOURCE], since Health Connect gives it a different id on each phone. Null
     * when this phone has no manual source.
     */
    private suspend fun target(ref: MedicalRecordRef): MedicalRecordRef? {
        if (ref.dataSourceId != MEDICAL_MANUAL_SOURCE) return ref
        val manual = repository.ownSources().firstOrNull { FhirSourceGrouper.sameBase(it.fhirBaseUri, ManualFhirWriter.SourceBaseUri) }
        return manual?.let { ref.copy(dataSourceId = it.id) }
    }

    private fun notFound(ref: MedicalRecordRef) =
        MedicalRecordDetailUiState(ref = ref, isLoading = false, error = ScreenError.NotFound, resourceType = ref.resourceType)

    private suspend fun build(ref: MedicalRecordRef): MedicalRecordDetailUiState {
        val record = repository.readRecords(listOf(ref)).firstOrNull() ?: return notFound(ref)
        val summary = withContext(dispatchers.default) { FhirSummaries.summarize(record.json) }
        val readable = readOrNothing { repository.readableCategories() }.toSet()
        val references = (listOfNotNull(summary.title) + summary.details.map { it.value })
            .filterIsInstance<SummaryValue.Reference>()
            .mapNotNull { MedicalRecordRows.refOf(ref.dataSourceId, it.reference) }
            .distinct()
        val named = summariesOf(references)
        val names = named.mapNotNull { (target, summary) -> summary.titleText?.let { target to it } }.toMap()
        // The medication a statement or prescription points at says what one unit holds.
        val ingredients = named.filterKeys { it.resourceType == ManualMedicationIngredients.ResourceType }.values
            .flatMap { medication -> medication.details.filter { it.field == SummaryField.INGREDIENT } }
        val source = readOrNothing { repository.allSources() }.firstOrNull { it.id == ref.dataSourceId }
            ?: readOrNothing { repository.ownSources() }.firstOrNull { it.id == ref.dataSourceId }
        val own = readOrNothing { repository.ownSources() }.any { it.id == ref.dataSourceId }
        fun value(value: SummaryValue): MedicalValue = medicalValue(value, ref.dataSourceId, names, readable)
        val isMedication = ref.resourceType == ManualRecordKind.MEDICATION.resourceType || ref.resourceType == ManualRecordKind.PRESCRIPTION.resourceType
        return MedicalRecordDetailUiState(
            isMedication = isMedication,
            trackedMedicationId = if (isMedication) trackedMedication(ref, source?.fhirBaseUri, own) else null,
            ref = ref,
            isLoading = false,
            resourceType = ref.resourceType,
            category = record.category,
            title = summary.title?.let(::value),
            status = summary.status,
            date = summary.date,
            value = summary.value,
            flag = summary.flag,
            details = (summary.details + ingredients).map { MedicalDetailRow(it.field, value(it.value), it.label) },
            contacts = references.mapNotNull { target -> named[target]?.let(::contactGroup) },
            reminder = reminders?.takeIf { ref.resourceType == ManualRecordKind.VISIT.resourceType }?.find(ref.resourceId),
            sourceName = source?.displayName,
            sourceUri = source?.fhirBaseUri,
            writtenByThisApp = own,
            rawJson = withContext(dispatchers.default) { prettyJson(record.json) },
            unverifiedCard = tagged(record.json, SmartHealthCards::isUnverified),
            convertedFromDstu2 = tagged(record.json, Dstu2ToR4::isConverted),
            document = documents?.let { store -> runCatching { store.documentFor(ref) }.getOrElse { if (it is CancellationException) throw it else null } },
        )
    }

    /** The Medication with [ref]'s id that [ref] points at, for a medication or a prescription that has one. */
    private suspend fun ownMedicationOf(ref: MedicalRecordRef): List<MedicalRecordRef> {
        if (ref.resourceType != ManualRecordKind.MEDICATION.resourceType && ref.resourceType != ManualRecordKind.PRESCRIPTION.resourceType) return emptyList()
        val json = repository.readRecords(listOf(ref)).firstOrNull()?.json ?: return emptyList()
        val record = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return emptyList()
        return listOfNotNull(ManualMedicationIngredients.ownMedicationId(record)?.let { ref.copy(resourceType = ManualMedicationIngredients.ResourceType, resourceId = it) })
    }

    /** Whether the record carries one of OpenVitals' own tags. A record that does not parse carries none. */
    private fun tagged(json: String, check: (JsonObject) -> Boolean): Boolean =
        runCatching { check(Json.parseToJsonElement(json).jsonObject) }.getOrDefault(false)

    /**
     * The medication this record belongs to: the one that has its id, for a medication entered by
     * hand, which is the tracker's own copy; or the one that was tracked from it.
     */
    private suspend fun trackedMedication(ref: MedicalRecordRef, sourceUri: String?, own: Boolean): String? {
        val plans = readOrNothing { medications?.plans().orEmpty() }
        val mirror = own && sourceUri != null && FhirSourceGrouper.sameBase(sourceUri, ManualFhirWriter.SourceBaseUri) &&
            ref.resourceType == ManualRecordKind.MEDICATION.resourceType
        return plans.map { it.medication }.firstOrNull { medication ->
            if (medication.isDeleted) return@firstOrNull false
            val origin = medication.origin
            (mirror && medication.id == ref.resourceId) ||
                (origin != null && sourceUri != null && origin.resourceType == ref.resourceType && origin.resourceId == ref.resourceId &&
                    FhirSourceGrouper.sameBase(origin.sourceUri, sourceUri))
        }?.id
    }

    /** The summary of each named record that exists and can be read. One unreadable record does not hide the rest. */
    private suspend fun summariesOf(refs: List<MedicalRecordRef>): Map<MedicalRecordRef, MedicalRecordSummary> {
        if (refs.isEmpty()) return emptyMap()
        val records = runCatching { repository.readRecords(refs) }.getOrElse { failure ->
            if (failure is CancellationException) throw failure
            refs.flatMap { ref -> readOrNothing { repository.readRecords(listOf(ref)) } }
        }
        return withContext(dispatchers.default) { records.associate { it.ref to FhirSummaries.summarize(it.json) } }
    }

    /** How the doctor, clinic or place [named] is reached, or null when its record says no way. */
    private fun contactGroup(named: MedicalRecordSummary): MedicalContactGroup? {
        val contacts = named.details.mapNotNull { it.value as? SummaryValue.Contact }
        val name = named.titleText ?: return null
        return MedicalContactGroup(name, contacts).takeIf { contacts.isNotEmpty() }
    }

    private companion object {
        const val TAG = "MedicalRecordDetail"
    }
}

/**
 * A reference shows the named record's title when it can be read, else its own display
 * text, else "needs access" when the target's category is declined, else the reference.
 */
internal fun medicalValue(
    value: SummaryValue,
    dataSourceId: String,
    names: Map<MedicalRecordRef, String>,
    readable: Set<MedicalCategory>,
): MedicalValue = when (value) {
    is SummaryValue.Text -> MedicalValue(value.text, value.caption)
    is SummaryValue.Timing -> MedicalValue(text = null, timing = value)
    is SummaryValue.Contact -> MedicalValue(value.value, contact = value)
    is SummaryValue.Reference -> {
        val target = MedicalRecordRows.refOf(dataSourceId, value.reference)
        val name = target?.let { names[it] } ?: value.display
        val category = target?.let { FhirResourceTypes.categoryOfType(it.resourceType) }
        when {
            name != null -> MedicalValue(name)
            category != null && category !in readable -> MedicalValue(null, needsAccess = category)
            else -> MedicalValue(value.reference)
        }
    }
}

private val PrettyJson = Json { prettyPrint = true }

internal fun prettyJson(json: String): String =
    runCatching { PrettyJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(json)) }.getOrDefault(json)
