package tech.mmarca.openvitals.data.local.medication

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Every query is a key lookup, a date range or an upsert. What decides anything is in the
 * methods with a body, which a test runs over an in-memory fake of the queries.
 */
@Dao
interface MedicationDao {
    @Query("SELECT * FROM medications WHERE deleted_at_millis IS NULL")
    suspend fun medications(): List<MedicationEntity>

    @Query("SELECT * FROM medications WHERE id = :id LIMIT 1")
    suspend fun medication(id: String): MedicationEntity?

    @Query("SELECT * FROM medication_schedules")
    suspend fun schedules(): List<MedicationScheduleEntity>

    @Query("SELECT * FROM medication_schedules WHERE medication_id = :medicationId")
    suspend fun schedulesOf(medicationId: String): List<MedicationScheduleEntity>

    @Query("SELECT * FROM medication_schedule_times")
    suspend fun times(): List<MedicationScheduleTimeEntity>

    @Query("SELECT * FROM medication_schedule_times WHERE medication_id = :medicationId")
    suspend fun timesOf(medicationId: String): List<MedicationScheduleTimeEntity>

    @Upsert
    suspend fun upsertMedication(medication: MedicationEntity)

    @Query("DELETE FROM medication_schedules WHERE medication_id = :medicationId")
    suspend fun deleteSchedules(medicationId: String)

    @Query("DELETE FROM medication_schedule_times WHERE medication_id = :medicationId")
    suspend fun deleteTimes(medicationId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSchedules(schedules: List<MedicationScheduleEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTimes(times: List<MedicationScheduleTimeEntity>)

    /** ISO dates sort as text, so the range is the days from [start] to [end], both included. */
    @Query("SELECT * FROM medication_doses WHERE date BETWEEN :start AND :end")
    suspend fun dosesBetween(start: String, end: String): List<MedicationDoseEntity>

    @Query("SELECT * FROM medication_doses WHERE medication_id = :medicationId AND slot = :slot LIMIT 1")
    suspend fun dose(medicationId: String, slot: String): MedicationDoseEntity?

    @Upsert
    suspend fun upsertDose(dose: MedicationDoseEntity)

    @Query("DELETE FROM medication_doses WHERE medication_id = :medicationId")
    suspend fun deleteDoses(medicationId: String)

    @Query("DELETE FROM medication_reminder_slots WHERE medication_id = :medicationId")
    suspend fun deleteReminderSlots(medicationId: String)

    /** What this phone did about the doses due since [sinceMillis]. */
    @Query("SELECT * FROM medication_reminder_slots WHERE due_at_millis >= :sinceMillis")
    suspend fun reminderSlotsSince(sinceMillis: Long): List<MedicationReminderSlotEntity>

    @Upsert
    suspend fun upsertReminderSlots(slots: List<MedicationReminderSlotEntity>)

    @Query("DELETE FROM medication_reminder_slots WHERE due_at_millis < :beforeMillis")
    suspend fun deleteReminderSlotsBefore(beforeMillis: Long)

    /** Emits on every change to the table. The number itself means nothing to the caller. */
    @Query("SELECT COUNT(*) FROM medications")
    fun observeMedications(): Flow<Int>

    @Query("SELECT COUNT(*) FROM medication_schedules")
    fun observeSchedules(): Flow<Int>

    @Query("SELECT COUNT(*) FROM medication_doses")
    fun observeDoses(): Flow<Int>

    /** A medication and every version of its schedule land together. Old versions go first, so an edit leaves none behind. */
    @Transaction
    suspend fun savePlan(medication: MedicationEntity, schedules: List<MedicationScheduleEntity>, times: List<MedicationScheduleTimeEntity>) {
        upsertMedication(medication)
        deleteSchedules(medication.id)
        deleteTimes(medication.id)
        insertSchedules(schedules)
        insertTimes(times)
    }

    /** The emptied row that marks a deleted medication replaces it, and its schedules, doses and reminder state go with it. */
    @Transaction
    suspend fun replaceWithTombstone(tombstone: MedicationEntity) {
        upsertMedication(tombstone)
        deleteSchedules(tombstone.id)
        deleteTimes(tombstone.id)
        deleteDoses(tombstone.id)
        deleteReminderSlots(tombstone.id)
    }

    /**
     * Writes [dose] only where nothing stands for its slot: no row, or one taken back. A tap on a
     * reminder that is still on screen then cannot overwrite what the user has since said in the
     * app. True when it wrote.
     */
    @Transaction
    suspend fun logIfUnlogged(dose: MedicationDoseEntity): Boolean {
        val standing = dose(dose.medicationId, dose.slot)
        if (standing != null && standing.status != MedicationDoseEntity.STATUS_CLEARED) return false
        upsertDose(dose)
        return true
    }
}
