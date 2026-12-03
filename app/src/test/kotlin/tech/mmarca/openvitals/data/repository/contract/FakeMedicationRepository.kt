package tech.mmarca.openvitals.data.repository.contract

import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.ReminderSlotState

/** Medications and dose logs in memory. Every write is announced, as Room announces a changed table. */
class FakeMedicationRepository : MedicationRepository {
    val stored = linkedMapOf<String, MedicationPlan>()
    val logs = linkedMapOf<Pair<String, String>, DoseLog>()
    val deleted = mutableListOf<String>()

    /** Thrown by the next read or write, then cleared. */
    var failure: Throwable? = null
    private val announced = MutableSharedFlow<Unit>(extraBufferCapacity = 64)

    private fun failIfAsked() {
        failure?.let {
            failure = null
            throw it
        }
    }

    override fun changes(): Flow<Unit> = announced

    override suspend fun plans(): List<MedicationPlan> {
        failIfAsked()
        return stored.values.toList()
    }

    override suspend fun plan(id: String): MedicationPlan? {
        failIfAsked()
        return stored[id]
    }

    override suspend fun save(plan: MedicationPlan) {
        failIfAsked()
        stored[plan.medication.id] = plan
        announced.tryEmit(Unit)
    }

    override suspend fun delete(id: String, at: Instant) {
        failIfAsked()
        if (stored.remove(id) != null) {
            deleted += id
            logs.keys.removeAll { it.first == id }
            announced.tryEmit(Unit)
        }
    }

    override suspend fun doses(from: LocalDate, to: LocalDate): List<DoseLog> {
        failIfAsked()
        return logs.values.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }
    }

    override suspend fun log(dose: DoseLog) {
        failIfAsked()
        logs[dose.medicationId to dose.slot] = dose
        announced.tryEmit(Unit)
    }

    val reminderStates = linkedMapOf<Pair<String, String>, ReminderSlotState>()

    override suspend fun reminderStates(since: Instant): List<ReminderSlotState> = reminderStates.values.filter { !it.dueAt.isBefore(since) }

    override suspend fun saveReminderStates(states: List<ReminderSlotState>) {
        states.forEach { reminderStates[it.medicationId to it.slot] = it }
    }

    override suspend fun pruneReminderStates(before: Instant) {
        reminderStates.values.removeAll { it.dueAt.isBefore(before) }
    }

    override suspend fun logIfUnlogged(dose: DoseLog): Boolean {
        val standing = logs[dose.medicationId to dose.slot]
        if (standing != null && standing.status != DoseStatus.CLEARED) return false
        log(dose)
        return true
    }
}
