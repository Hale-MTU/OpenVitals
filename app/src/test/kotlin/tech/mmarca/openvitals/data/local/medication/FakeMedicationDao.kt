package tech.mmarca.openvitals.data.local.medication

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The queries of [MedicationDao] over maps. The methods with a body are the real ones, inherited,
 * so what they decide is what a test sees. Each write moves [writes], as Room invalidates a table.
 */
class FakeMedicationDao : MedicationDao {
    val medicationRows = linkedMapOf<String, MedicationEntity>()
    val scheduleRows = mutableListOf<MedicationScheduleEntity>()
    val timeRows = mutableListOf<MedicationScheduleTimeEntity>()
    val doseRows = linkedMapOf<Pair<String, String>, MedicationDoseEntity>()
    val reminderRows = mutableListOf<MedicationReminderSlotEntity>()
    private val writes = MutableStateFlow(0)

    private fun wrote() {
        writes.value += 1
    }

    override suspend fun medications(): List<MedicationEntity> = medicationRows.values.filter { it.deletedAtMillis == null }

    override suspend fun medicationsWithDeleted(): List<MedicationEntity> = medicationRows.values.toList()

    override suspend fun medication(id: String): MedicationEntity? = medicationRows[id]

    override suspend fun schedules(): List<MedicationScheduleEntity> = scheduleRows.toList()

    override suspend fun schedulesOf(medicationId: String): List<MedicationScheduleEntity> = scheduleRows.filter { it.medicationId == medicationId }

    override suspend fun times(): List<MedicationScheduleTimeEntity> = timeRows.toList()

    override suspend fun timesOf(medicationId: String): List<MedicationScheduleTimeEntity> = timeRows.filter { it.medicationId == medicationId }

    override suspend fun upsertMedication(medication: MedicationEntity) {
        medicationRows[medication.id] = medication
        wrote()
    }

    override suspend fun deleteSchedules(medicationId: String) {
        scheduleRows.removeAll { it.medicationId == medicationId }
        wrote()
    }

    override suspend fun deleteTimes(medicationId: String) {
        timeRows.removeAll { it.medicationId == medicationId }
        wrote()
    }

    override suspend fun insertSchedules(schedules: List<MedicationScheduleEntity>) {
        schedules.forEach { row -> scheduleRows.removeAll { it.medicationId == row.medicationId && it.effectiveFrom == row.effectiveFrom } }
        scheduleRows += schedules
        wrote()
    }

    override suspend fun insertTimes(times: List<MedicationScheduleTimeEntity>) {
        times.forEach { row ->
            timeRows.removeAll { it.medicationId == row.medicationId && it.effectiveFrom == row.effectiveFrom && it.time == row.time }
        }
        timeRows += times
        wrote()
    }

    override suspend fun dosesBetween(start: String, end: String): List<MedicationDoseEntity> = doseRows.values.filter { it.date in start..end }

    override suspend fun dosesTakenSince(sinceMillis: Long): List<MedicationDoseEntity> =
        doseRows.values.filter { row -> row.status == "TAKEN" && (row.takenAtMillis ?: Long.MIN_VALUE) > sinceMillis }

    override suspend fun dose(medicationId: String, slot: String): MedicationDoseEntity? = doseRows[medicationId to slot]

    override suspend fun upsertDose(dose: MedicationDoseEntity) {
        doseRows[dose.medicationId to dose.slot] = dose
        wrote()
    }

    override suspend fun deleteDoses(medicationId: String) {
        doseRows.keys.removeAll { it.first == medicationId }
        wrote()
    }

    override suspend fun deleteReminderSlots(medicationId: String) {
        reminderRows.removeAll { it.medicationId == medicationId }
        wrote()
    }

    override suspend fun reminderSlotsSince(sinceMillis: Long): List<MedicationReminderSlotEntity> = reminderRows.filter { it.dueAtMillis >= sinceMillis }

    /** Not a write the screens are told of: reminder state is this phone's own bookkeeping. */
    override suspend fun upsertReminderSlots(slots: List<MedicationReminderSlotEntity>) {
        slots.forEach { row -> reminderRows.removeAll { it.medicationId == row.medicationId && it.slot == row.slot } }
        reminderRows += slots
    }

    override suspend fun deleteReminderSlotsBefore(beforeMillis: Long) {
        reminderRows.removeAll { it.dueAtMillis < beforeMillis }
    }

    override fun observeMedications(): Flow<Int> = writes

    override fun observeSchedules(): Flow<Int> = writes

    override fun observeDoses(): Flow<Int> = writes
}
