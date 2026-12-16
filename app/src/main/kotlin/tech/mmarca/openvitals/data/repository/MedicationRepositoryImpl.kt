package tech.mmarca.openvitals.data.repository

import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.performance.DefaultDispatcherProvider
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.data.local.medication.MedicationDao
import tech.mmarca.openvitals.data.local.medication.planOf
import tech.mmarca.openvitals.data.local.medication.scheduleEntities
import tech.mmarca.openvitals.data.local.medication.timeEntities
import tech.mmarca.openvitals.data.local.medication.toDomain
import tech.mmarca.openvitals.data.local.medication.toEntity
import tech.mmarca.openvitals.data.local.medication.tombstone
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.ReminderSlotState

/**
 * Tracked medications live in Room because Health Connect cannot own them. It has no record for
 * a schedule, it refuses the FHIR type a dose log would be (MedicationAdministration), and its
 * medical records exist only from Android 14, while a reminder has to work on every phone the app
 * runs on.
 */
@Singleton
class MedicationRepositoryImpl @Inject constructor(
    private val dao: MedicationDao,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
) : MedicationRepository {

    override fun changes(): Flow<Unit> =
        combine(dao.observeMedications(), dao.observeSchedules(), dao.observeDoses()) { _, _, _ -> }.drop(1)

    override suspend fun plans(): List<MedicationPlan> = withContext(dispatchers.io) {
        val schedules = dao.schedules().groupBy { it.medicationId }
        val times = dao.times().groupBy { it.medicationId }
        dao.medications().map { medication -> planOf(medication, schedules[medication.id].orEmpty(), times[medication.id].orEmpty()) }
    }

    override suspend fun plan(id: String): MedicationPlan? = withContext(dispatchers.io) {
        dao.medication(id)?.takeIf { it.deletedAtMillis == null }?.let { planOf(it, dao.schedulesOf(id), dao.timesOf(id)) }
    }

    override suspend fun save(plan: MedicationPlan) = withContext(dispatchers.io) {
        dao.savePlan(plan.medication.toEntity(), plan.scheduleEntities(), plan.timeEntities())
    }

    override suspend fun delete(id: String, at: Instant) = withContext(dispatchers.io) {
        val medication = dao.medication(id)?.takeIf { it.deletedAtMillis == null } ?: return@withContext
        dao.replaceWithTombstone(medication.toDomain().tombstone(at))
    }

    override suspend fun doses(from: LocalDate, to: LocalDate): List<DoseLog> = withContext(dispatchers.io) {
        dao.dosesBetween(from.toString(), to.toString()).mapNotNull { it.toDomain() }
    }

    override suspend fun dosesTakenSince(since: Instant): List<DoseLog> = withContext(dispatchers.io) {
        dao.dosesTakenSince(since.toEpochMilli()).mapNotNull { it.toDomain() }
    }

    override suspend fun log(dose: DoseLog) = withContext(dispatchers.io) {
        dao.upsertDose(dose.toEntity())
    }

    override suspend fun logIfUnlogged(dose: DoseLog): Boolean = withContext(dispatchers.io) {
        dao.logIfUnlogged(dose.toEntity())
    }

    override suspend fun plansWithDeleted(): List<MedicationPlan> = withContext(dispatchers.io) {
        val schedules = dao.schedules().groupBy { it.medicationId }
        val times = dao.times().groupBy { it.medicationId }
        dao.medicationsWithDeleted().map { medication -> planOf(medication, schedules[medication.id].orEmpty(), times[medication.id].orEmpty()) }
    }

    override suspend fun mergeFromSync(plan: MedicationPlan): Boolean = withContext(dispatchers.io) {
        // A mark is rebuilt here, so nothing a deleted medication said arrives with it.
        val deletedAt = plan.medication.deletedAt
        val medication = if (deletedAt != null) plan.medication.tombstone(deletedAt) else plan.medication.toEntity()
        dao.mergePlan(medication, plan.scheduleEntities(), plan.timeEntities())
    }

    override suspend fun mergeFromSync(dose: DoseLog): Boolean = withContext(dispatchers.io) {
        dao.mergeDose(dose.toEntity())
    }

    override suspend fun reminderStates(since: Instant): List<ReminderSlotState> = withContext(dispatchers.io) {
        dao.reminderSlotsSince(since.toEpochMilli()).map { it.toDomain() }
    }

    override suspend fun saveReminderStates(states: List<ReminderSlotState>) = withContext(dispatchers.io) {
        if (states.isNotEmpty()) dao.upsertReminderSlots(states.map { it.toEntity() })
    }

    override suspend fun pruneReminderStates(before: Instant) = withContext(dispatchers.io) {
        dao.deleteReminderSlotsBefore(before.toEpochMilli())
    }
}
