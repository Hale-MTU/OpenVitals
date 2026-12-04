package tech.mmarca.openvitals.domain.usecase

import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import tech.mmarca.openvitals.core.presentation.isPermissionFailure
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.domain.medical.FhirSourceGrouper
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.recordDraft
import tech.mmarca.openvitals.domain.model.MedicalRecordRef

/** Where a tracked medication stands in medical records. */
sealed interface MedicationRecordState {
    /** Not looked at yet. */
    data object Unknown : MedicationRecordState

    /** This phone has no medical records, so the medication lives in the tracker alone. */
    data object Unavailable : MedicationRecordState

    /** The medication is in medical records as [ref], saying what the tracker says. */
    data class Mirrored(val ref: MedicalRecordRef) : MedicationRecordState

    /**
     * The medication was tracked from a record of another source, which is never rewritten and
     * gets no twin. [ref] is that record, or null when its source is no longer on this phone.
     */
    data class Linked(val ref: MedicalRecordRef?) : MedicationRecordState

    /** OpenVitals may not write medical records. */
    data object NeedsWriteAccess : MedicationRecordState

    /** The first record written needs the owner's name, which nothing here knows yet. */
    data object NeedsOwnerName : MedicationRecordState

    /** The write failed for another reason. The tracker is unaffected. */
    data object Failed : MedicationRecordState
}

/**
 * Keeps a tracked medication in medical records too, as a `MedicationStatement` in the source of
 * records entered by hand. The record has the medication's id, so a later edit updates it and a
 * record of that source the medication was tracked from is the same one. A medication tracked
 * from another source's record is linked to it instead. The schedule and the dose log stay in the
 * app: Health Connect holds neither.
 *
 * The tracker never waits on this and never fails with it: a medication is saved first, and this
 * runs after.
 */
class MirrorMedicationUseCase @Inject constructor(
    private val repository: MedicalRecordsRepository,
    private val saveRecord: SaveManualMedicalRecordUseCase,
) {
    /**
     * Writes [plan] as it stands at [now], unless the record already says the same.
     * [scheduleWords] is the schedule in the user's language and [sourceName] names the source the
     * first time it is made. A failure other than a missing grant is thrown.
     */
    suspend operator fun invoke(plan: MedicationPlan, scheduleWords: String, sourceName: String, now: ZonedDateTime): MedicationRecordState {
        if (!repository.isAvailable()) return MedicationRecordState.Unavailable
        return try {
            plan.medication.origin?.let { origin ->
                // Nothing is written for it, so nothing here needs a grant: without one the record is just not offered.
                val sources = runCatching { repository.allSources() }.getOrElse { if (it is CancellationException) throw it else emptyList() }
                val source = sources.firstOrNull { FhirSourceGrouper.sameBase(it.fhirBaseUri, origin.sourceUri) }
                return MedicationRecordState.Linked(source?.let { MedicalRecordRef(it.id, origin.resourceType, origin.resourceId) })
            }
            if (!repository.canWrite()) return MedicationRecordState.NeedsWriteAccess
            val id = plan.medication.id
            val stored = saveRecord.stored(ManualRecordKind.MEDICATION, id)?.let { ManualFhirWriter.draftOf(ManualRecordKind.MEDICATION, it) }
            val draft = plan.recordDraft(now.toLocalDate(), now.zone, scheduleWords, stored)
            // The record is as old as the medication's last edit, so writing it again changes nothing.
            when (val saved = saveRecord(draft, now.toLocalDate(), sourceName, editId = id, now = plan.medication.updatedAt, skipUnchanged = true)) {
                is ManualSaveResult.Saved -> MedicationRecordState.Mirrored(saved.ref)
                ManualSaveResult.NeedsIdentity -> MedicationRecordState.NeedsOwnerName
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            if (failure.isPermissionFailure()) MedicationRecordState.NeedsWriteAccess else throw failure
        }
    }

    /** Deletes the record of a medication that was deleted. Nothing happens where there is none, or no way to. */
    suspend fun remove(medicationId: String) {
        if (!repository.isAvailable() || !repository.canWrite()) return
        val ref = saveRecord.refOf(ManualRecordKind.MEDICATION, medicationId) ?: return
        if (repository.readRecords(listOf(ref)).isNotEmpty()) repository.delete(listOf(ref))
    }
}
