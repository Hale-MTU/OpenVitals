package tech.mmarca.openvitals.features.devicesync.store

import android.util.Log
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.Medication
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore

/** The medication types a sync carries. The reminder state is each phone's own and has none. */
object MedicationSyncTypes {
    /** A medication with every version of its schedule, or the mark a deleted one leaves. */
    const val MEDICATION = "Medication"

    /** What was said of one dose: taken, skipped, or taken back. */
    const val DOSE = "MedicationDose"

    val all: List<String> = listOf(MEDICATION, DOSE)
}

/**
 * Tracked medications and their dose log between two phones. They are the app's own (Room), so
 * Health Connect is not asked and no grant is needed.
 *
 * The newer edit wins, per medication and per dose. A medication travels whole, with its schedule
 * history, whatever dates were chosen for the sync: half a schedule is a wrong schedule. A deleted
 * medication travels as its mark, so the other phone deletes it too instead of sending it back,
 * and an undone dose travels as a log taken back. Doses follow the dates chosen, by the day they
 * count on. A dose whose medication is not on the receiving phone, or is deleted there, is not
 * written.
 *
 * The comparison is made where the row is written, in one transaction, and not in [accepts]: an
 * older copy is then counted as neither added nor refused, which is what it is.
 */
class MedicationSyncStore(
    private val repository: MedicationRepository,
    windowStart: Instant,
    windowEnd: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
) : SyncRecordStore {
    private val firstDay: LocalDate = windowStart.atZone(zone).toLocalDate()

    // A day of slack past the end, as the other stores give: "until now" on one phone is a little later on the other.
    private val lastDay: LocalDate = windowEnd.atZone(zone).toLocalDate().plusDays(1)

    override fun readKeys(types: Set<String>): Flow<String> = flow {
        if (MedicationSyncTypes.MEDICATION in types) repository.plansWithDeleted().forEach { emit(medicationKey(it.medication)) }
        if (MedicationSyncTypes.DOSE in types) repository.doses(firstDay, lastDay).forEach { emit(doseKey(it)) }
    }

    /** Medications before doses, so a dose finds its medication already written on the other side. */
    override fun readItemChunks(types: Set<String>, chunkSize: Int): Flow<List<SyncItem>> = flow {
        val items = buildList {
            if (MedicationSyncTypes.MEDICATION in types) {
                repository.plansWithDeleted().forEach { add(SyncItem(medicationKey(it.medication), MedicationSyncTypes.MEDICATION, MedicationSyncCodec.encode(it))) }
            }
            if (MedicationSyncTypes.DOSE in types) {
                repository.doses(firstDay, lastDay).forEach { add(SyncItem(doseKey(it), MedicationSyncTypes.DOSE, MedicationSyncCodec.encode(it))) }
            }
        }
        items.chunked(chunkSize.coerceAtLeast(1)).forEach { emit(it) }
    }

    /** A dose outside the dates chosen here is refused. What cannot be read is let through, for the write to skip and count. */
    override fun accepts(item: SyncItem): Boolean = when (item.recordType) {
        MedicationSyncTypes.MEDICATION -> true
        MedicationSyncTypes.DOSE -> MedicationSyncCodec.decodeDose(item.payload)?.let { !it.date.isBefore(firstDay) && !it.date.isAfter(lastDay) } ?: true
        else -> false
    }

    override suspend fun writeItems(items: List<SyncItem>): Set<String> {
        val written = mutableSetOf<String>()
        var unreadable = 0
        for (item in items) {
            try {
                val landed = when (item.recordType) {
                    MedicationSyncTypes.MEDICATION -> MedicationSyncCodec.decodePlan(item.payload)?.let { plan ->
                        repository.mergeFromSync(plan.keepingWhatIsNotCarried(item.payload))
                    }
                    MedicationSyncTypes.DOSE -> MedicationSyncCodec.decodeDose(item.payload)?.let { repository.mergeFromSync(it) }
                    else -> false
                }
                if (landed == null) unreadable++
                if (landed == true) written += item.key
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                Log.w(TAG, "write failed for ${item.recordType}: ${failure::class.java.simpleName}")
            }
        }
        if (unreadable > 0) Log.w(TAG, "skipped $unreadable medication items this build cannot read")
        return written
    }

    /** A medication from a build that knows no nutrients, or no supply, with what this phone holds for them. */
    private suspend fun MedicationPlan.keepingWhatIsNotCarried(payload: ByteArray): MedicationPlan {
        val nutrients = MedicationSyncCodec.carriesNutrients(payload)
        val supply = MedicationSyncCodec.carriesSupply(payload)
        if (nutrients && supply) return this
        val here = repository.plan(medication.id)?.medication
        return copy(
            medication = medication.copy(
                nutrients = if (nutrients) medication.nutrients else here?.nutrients.orEmpty(),
                supply = if (supply) medication.supply else here?.supply,
            ),
        )
    }

    private companion object {
        const val TAG = "DeviceSync"
    }
}

/**
 * One key per edit: the same medication at the same edit is the same item on both phones and is
 * skipped as already there, and a newer edit is a new item.
 */
internal fun medicationKey(medication: Medication): String = fingerprintOf(listOf("medication", medication.id, medication.updatedAt.toEpochMilli()))

internal fun doseKey(dose: DoseLog): String = fingerprintOf(listOf("dose", dose.medicationId, dose.slot, dose.updatedAt.toEpochMilli()))
