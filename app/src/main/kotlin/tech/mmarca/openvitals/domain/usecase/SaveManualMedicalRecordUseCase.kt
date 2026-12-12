package tech.mmarca.openvitals.domain.usecase

import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.domain.medical.FhirSourceGrouper
import tech.mmarca.openvitals.domain.medical.FhirVersionDetector
import tech.mmarca.openvitals.domain.medical.ManualDirectory
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualMedicationIngredients
import tech.mmarca.openvitals.domain.medical.ManualRecordDraft
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medical.ManualReference
import tech.mmarca.openvitals.domain.medical.MedicalImportPlanner
import tech.mmarca.openvitals.domain.medical.PatientIdentity
import tech.mmarca.openvitals.domain.medical.canonical
import tech.mmarca.openvitals.domain.model.MedicalCategory
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import tech.mmarca.openvitals.domain.model.MedicalRecordSource

sealed interface ManualSaveResult {
    data class Saved(val ref: MedicalRecordRef) : ManualSaveResult

    /** The owner's name is not known yet: the form asks once, then saves again. */
    data object NeedsIdentity : ManualSaveResult
}

/**
 * Saves a manual entry into the one manual source, `openvitals://manual`. The first entry also
 * writes the owner's Patient record, taken from a Patient this app can read or else from what
 * the user typed. Health Connect is the only copy of it.
 */
class SaveManualMedicalRecordUseCase @Inject constructor(
    private val repository: MedicalRecordsRepository,
) {
    /** True when the next save needs the owner's name first. */
    suspend fun needsIdentity(): Boolean {
        val source = manualSource()
        return (source == null || !hasPatient(source)) && readablePatient() == null
    }

    /**
     * The doctors, clinics and places already in the manual source, for the form to offer. Empty
     * when there is no source yet, or no read access to practitioner details or visits.
     */
    suspend fun directory(): ManualDirectory {
        val source = manualSource() ?: return ManualDirectory()
        suspend fun read(category: MedicalCategory, kind: ManualRecordKind): List<ManualReference> =
            runCatching { repository.readCategory(category, setOf(source.id)) }
                .getOrElse { if (it is CancellationException) throw it else emptyList() }
                .filter { it.ref.resourceType == kind.resourceType }
                .mapNotNull { record ->
                    val name = ManualFhirWriter.draftOf(kind, Json.parseToJsonElement(record.json).jsonObject).name
                    name.takeIf { it.isNotBlank() }?.let { ManualReference(kind.resourceType, it, record.ref.resourceId) }
                }
                .sortedBy { it.display.lowercase() }
        return ManualDirectory(
            practitioners = read(MedicalCategory.PRACTITIONER_DETAILS, ManualRecordKind.PRACTITIONER),
            organizations = read(MedicalCategory.VISITS, ManualRecordKind.ORGANIZATION),
            locations = read(MedicalCategory.VISITS, ManualRecordKind.LOCATION),
        )
    }

    /** The stored record for an edit, or null when it is gone. */
    suspend fun stored(kind: ManualRecordKind, id: String): JsonObject? {
        val source = manualSource() ?: return null
        return repository.readRecords(listOf(MedicalRecordRef(source.id, kind.resourceType, id)))
            .firstOrNull()?.let { Json.parseToJsonElement(it.json).jsonObject }
    }

    /**
     * A stored record as the form shows it. A medication or a prescription that points at its own
     * Medication takes its name and nutrients from there.
     */
    suspend fun storedDraft(kind: ManualRecordKind, id: String): ManualRecordDraft? {
        val record = stored(kind, id) ?: return null
        return ManualFhirWriter.draftOf(kind, record, medication = ownMedication(kind, record))
    }

    /**
     * Deletes a record typed in, such as a doctor the form should no longer offer. Records that
     * name it keep the name they carry beside the reference. A medication's own Medication goes
     * with it, so no bare definition is left behind.
     */
    suspend fun delete(kind: ManualRecordKind, id: String) {
        val ref = refOf(kind, id) ?: return
        val medication = stored(kind, id)?.let { ownMedication(kind, it) }?.let { ref.copy(resourceType = ManualMedicationIngredients.ResourceType) }
        repository.delete(listOfNotNull(ref, medication))
    }

    /** The Medication [record] points at when it is the record's own, the one with its id. */
    private suspend fun ownMedication(kind: ManualRecordKind, record: JsonObject): JsonObject? {
        if (!kind.hasDosage) return null
        val id = ManualMedicationIngredients.ownMedicationId(record) ?: return null
        val source = manualSource() ?: return null
        return repository.readRecords(listOf(MedicalRecordRef(source.id, ManualMedicationIngredients.ResourceType, id)))
            .firstOrNull()?.let { Json.parseToJsonElement(it.json).jsonObject }
    }

    /** Where a manual record with [id] is, or would be. Null while there is no manual source. */
    suspend fun refOf(kind: ManualRecordKind, id: String): MedicalRecordRef? =
        manualSource()?.let { MedicalRecordRef(it.id, kind.resourceType, id) }

    /**
     * [editId] updates that record and keeps its other fields; with no record of that id yet, it
     * is the id the new one gets. [identity] is what the user typed when [needsIdentity] said so.
     * [sourceName] names the manual source the first time it is made. With [skipUnchanged], a
     * record that already says all of [draft] is not written again.
     */
    suspend operator fun invoke(
        draft: ManualRecordDraft,
        today: LocalDate,
        sourceName: String,
        identity: PatientIdentity? = null,
        editId: String? = null,
        now: Instant = Instant.now(),
        skipUnchanged: Boolean = false,
    ): ManualSaveResult {
        val existing = manualSource()
        val needsPatient = existing == null || !hasPatient(existing)
        val owner = if (needsPatient) identity ?: readablePatient() ?: return ManualSaveResult.NeedsIdentity else null
        val source = existing ?: repository.createSource(
            fhirBaseUri = ManualFhirWriter.SourceBaseUri,
            displayName = MedicalImportPlanner.uniqueName(sourceName, repository.ownSources(), today),
            fhirVersion = FhirVersionDetector.R4,
        )
        val id = editId ?: UUID.randomUUID().toString()
        val base = editId?.let { stored(draft.kind, it) }
        val baseMedication = base?.let { ownMedication(draft.kind, it) }
        val (linked, newReferences) = ManualFhirWriter.linkNewReferences(draft, today, { UUID.randomUUID().toString() }, savedAt = now)
        val record = ManualFhirWriter.resource(linked, id, today, base, savedAt = now)
        val medication = ManualFhirWriter.medication(linked, id, baseMedication, savedAt = now)
        val ref = MedicalRecordRef(source.id, draft.kind.resourceType, id)
        val unchanged = base != null && record.canonical() == base.canonical() && medication?.canonical() == baseMedication?.canonical()
        if (skipUnchanged && owner == null && newReferences.isEmpty() && unchanged) {
            return ManualSaveResult.Saved(ref)
        }
        // One transaction: the owner's record, any new doctor or clinic, the medication's ingredients and the entry are written together, or none is.
        val jsons = (listOfNotNull(owner?.let(ManualFhirWriter::patient)) + newReferences + listOfNotNull(medication) + record).map { it.toString() }
        repository.upsert(source.id, source.fhirVersion, jsons)
        // Nutrients taken off: the entry names its medication in place again, and the Medication it pointed at goes.
        if (medication == null && baseMedication != null) {
            repository.delete(listOf(MedicalRecordRef(source.id, ManualMedicationIngredients.ResourceType, id)))
        }
        return ManualSaveResult.Saved(ref)
    }

    private suspend fun manualSource(): MedicalRecordSource? =
        repository.ownSources().firstOrNull { FhirSourceGrouper.sameBase(it.fhirBaseUri, ManualFhirWriter.SourceBaseUri) }

    private suspend fun hasPatient(source: MedicalRecordSource): Boolean =
        repository.readRecords(listOf(MedicalRecordRef(source.id, "Patient", ManualFhirWriter.PatientId))).isNotEmpty()

    /** The first named Patient this app can read. Without access to personal details there is none. */
    private suspend fun readablePatient(): PatientIdentity? {
        val patients = runCatching { repository.readCategory(MedicalCategory.PERSONAL_DETAILS) }
            .getOrElse { if (it is CancellationException) throw it else emptyList() }
        return patients.asSequence()
            .filter { it.ref.resourceType == "Patient" }
            .map { PatientIdentity.of(Json.parseToJsonElement(it.json).jsonObject) }
            .firstOrNull { it.givenNames.isNotEmpty() || it.familyNames.isNotEmpty() }
    }
}
