package tech.mmarca.openvitals.features.medications

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.usecase.MedicationRecordState
import tech.mmarca.openvitals.domain.usecase.MirrorMedicationUseCase

/**
 * The copy of a tracked medication in medical records, as the screens see it. A screen saves the
 * medication first and asks for the copy after; no call here fails or holds a save back.
 */
interface MedicationRecordMirror {
    /** What to ask for when the state is [MedicationRecordState.NeedsWriteAccess]. */
    val writePermissions: Set<String>

    /** Writes the medication's record after a change to it. The write outlives the screen that asked. */
    fun request(medicationId: String)

    /** Writes the record where it differs, and says where the medication stands. */
    suspend fun sync(medicationId: String): MedicationRecordState

    /** Deletes the record of a medication that was deleted. */
    fun requestRemoval(medicationId: String)
}

/** No medical records at all, as in a test of a screen that is not about them. */
object NoMedicationRecordMirror : MedicationRecordMirror {
    override val writePermissions: Set<String> = emptySet()

    override fun request(medicationId: String) = Unit

    override suspend fun sync(medicationId: String): MedicationRecordState = MedicationRecordState.Unavailable

    override fun requestRemoval(medicationId: String) = Unit
}

/**
 * Runs [MirrorMedicationUseCase] one medication at a time, in a scope of its own so that a write
 * begun as a screen closes still ends. Only a screen asks, so nothing is written from the
 * background, where Health Connect would refuse it.
 */
@Singleton
class HealthConnectMedicationRecordMirror(
    private val medications: MedicationRepository,
    private val medicalRecords: MedicalRecordsRepository,
    private val mirror: MirrorMedicationUseCase,
    private val words: MedicationScheduleWords,
    dispatchers: DispatcherProvider,
    private val clock: () -> ZonedDateTime = ZonedDateTime::now,
) : MedicationRecordMirror {

    @Inject
    constructor(
        medications: MedicationRepository,
        medicalRecords: MedicalRecordsRepository,
        mirror: MirrorMedicationUseCase,
        formatters: DateTimeFormatterProvider,
        @ApplicationContext context: Context,
        dispatchers: DispatcherProvider,
    ) : this(medications, medicalRecords, mirror, ResourceScheduleWords(context, formatters), dispatchers)

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val writing = Mutex()

    override val writePermissions: Set<String> get() = medicalRecords.writePermissions

    override fun request(medicationId: String) {
        scope.launch { write(medicationId) }
    }

    override suspend fun sync(medicationId: String): MedicationRecordState = scope.async { write(medicationId) }.await()

    override fun requestRemoval(medicationId: String) {
        scope.launch {
            guarded(Unit) { writing.withLock { mirror.remove(medicationId) } }
        }
    }

    private suspend fun write(medicationId: String): MedicationRecordState = guarded(MedicationRecordState.Failed) {
        writing.withLock {
            val plan = medications.plan(medicationId) ?: return@withLock MedicationRecordState.Unavailable
            mirror(plan, words.schedule(plan), words.sourceName(), clock())
        }
    }

    /** A failure costs the copy, never the caller. The log gets the failure, not the medication. */
    private suspend fun <T> guarded(fallback: T, work: suspend () -> T): T = try {
        work()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Exception) {
        Log.w(TAG, "Writing a medication to medical records failed", failure)
        fallback
    }

    private companion object {
        const val TAG = "MedicationRecordMirror"
    }
}

/** The words a medication's record needs, in the user's language. */
interface MedicationScheduleWords {
    /** The schedule in force, or the one an archived medication last had. Empty when it never had one. */
    fun schedule(plan: MedicationPlan): String

    /** The name of the source of records entered by hand, used the first time it is made. */
    fun sourceName(): String
}

internal class ResourceScheduleWords(
    private val context: Context,
    private val formatters: DateTimeFormatterProvider,
) : MedicationScheduleWords {
    override fun schedule(plan: MedicationPlan): String {
        val version = plan.current ?: plan.versions.maxByOrNull { it.effectiveFrom }
        return scheduleWords(context.resources, ScheduleSummary(version?.rule, version?.times.orEmpty()), formatters).orEmpty()
    }

    override fun sourceName(): String = context.getString(R.string.medical_entry_source_name)
}
