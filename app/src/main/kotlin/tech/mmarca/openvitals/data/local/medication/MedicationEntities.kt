package tech.mmarca.openvitals.data.local.medication

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A medication the user tracks. [id] is a UUID, and also the FHIR id of the record that mirrors it
 * in medical records. A deleted one keeps its row, emptied, with [deletedAtMillis] set, so a
 * phone-to-phone sync does not bring it back. [nutrients] is a JSON object of what one unit
 * holds, by nutrient name, in grams or kcal: `{"VITAMIN_D":2.5E-5}`. Added in version 28, empty
 * for every medication saved before. The three supply columns came in version 29 and are null
 * together when nobody counts what is left of it.
 */
@Entity(tableName = "medications")
data class MedicationEntity(
    @PrimaryKey val id: String,
    val name: String,
    val nickname: String?,
    val form: String,
    @ColumnInfo(name = "strength_value") val strengthValue: Double?,
    @ColumnInfo(name = "strength_unit") val strengthUnit: String?,
    @ColumnInfo(name = "active_ingredient") val activeIngredient: String?,
    /** A JSON array of the codes a register or a record gave it. Carried, never looked up. */
    val codings: String,
    val note: String,
    val color: String?,
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "end_date") val endDate: String?,
    @ColumnInfo(name = "archived_at_millis") val archivedAtMillis: Long?,
    @ColumnInfo(name = "origin_source_uri") val originSourceUri: String?,
    @ColumnInfo(name = "origin_resource_type") val originResourceType: String?,
    @ColumnInfo(name = "origin_resource_id") val originResourceId: String?,
    @ColumnInfo(name = "created_at_millis") val createdAtMillis: Long,
    @ColumnInfo(name = "updated_at_millis") val updatedAtMillis: Long,
    @ColumnInfo(name = "deleted_at_millis") val deletedAtMillis: Long?,
    @ColumnInfo(defaultValue = "{}") val nutrients: String = "{}",
    @ColumnInfo(name = "supply_count") val supplyCount: Double? = null,
    @ColumnInfo(name = "supply_counted_at_millis") val supplyCountedAtMillis: Long? = null,
    @ColumnInfo(name = "supply_remind_at") val supplyRemindAt: Double? = null,
)

/**
 * One version of a medication's schedule, from [effectiveFrom] until [effectiveTo], both local
 * date-times to the minute, which sort as text. An edit adds a version and never rewrites one.
 */
@Entity(tableName = "medication_schedules", primaryKeys = ["medication_id", "effective_from"])
data class MedicationScheduleEntity(
    @ColumnInfo(name = "medication_id") val medicationId: String,
    @ColumnInfo(name = "effective_from") val effectiveFrom: String,
    @ColumnInfo(name = "effective_to") val effectiveTo: String?,
    val kind: String,
    /** Monday is bit 0. Zero for a kind that names no days. */
    @ColumnInfo(name = "days_of_week") val daysOfWeek: Int,
    @ColumnInfo(name = "interval_days") val intervalDays: Int?,
    @ColumnInfo(name = "cycle_on_days") val cycleOnDays: Int?,
    @ColumnInfo(name = "cycle_off_days") val cycleOffDays: Int?,
    @ColumnInfo(name = "anchor_date") val anchorDate: String?,
    @ColumnInfo(name = "default_quantity") val defaultQuantity: Double?,
)

/** One time of day in a schedule version. The key holds the time, so a version cannot have it twice. */
@Entity(tableName = "medication_schedule_times", primaryKeys = ["medication_id", "effective_from", "time"])
data class MedicationScheduleTimeEntity(
    @ColumnInfo(name = "medication_id") val medicationId: String,
    @ColumnInfo(name = "effective_from") val effectiveFrom: String,
    val time: String,
    val quantity: Double,
)

/**
 * What was said of one dose. [slot] is when it was due, or an id for one that was not scheduled,
 * so a notification, the screen and another phone all write the same row and a dose is never
 * logged twice.
 */
@Entity(tableName = "medication_doses", primaryKeys = ["medication_id", "slot"], indices = [Index("date")])
data class MedicationDoseEntity(
    @ColumnInfo(name = "medication_id") val medicationId: String,
    val slot: String,
    val date: String,
    val status: String,
    val quantity: Double?,
    @ColumnInfo(name = "taken_at_millis") val takenAtMillis: Long?,
    @ColumnInfo(name = "zone_offset_seconds") val zoneOffsetSeconds: Int?,
    @ColumnInfo(name = "updated_at_millis") val updatedAtMillis: Long,
) {
    companion object {
        /** A log taken back. The row stays, so another phone learns of it. */
        const val STATUS_CLEARED = "CLEARED"
    }
}

/** What this phone did about one dose's reminder. It is this phone's own and never travels in a sync. */
@Entity(tableName = "medication_reminder_slots", primaryKeys = ["medication_id", "slot"])
data class MedicationReminderSlotEntity(
    @ColumnInfo(name = "medication_id") val medicationId: String,
    val slot: String,
    @ColumnInfo(name = "due_at_millis") val dueAtMillis: Long,
    @ColumnInfo(name = "notified_at_millis") val notifiedAtMillis: Long?,
    @ColumnInfo(name = "follow_up_at_millis") val followUpAtMillis: Long?,
    @ColumnInfo(name = "snoozed_until_millis") val snoozedUntilMillis: Long?,
)
