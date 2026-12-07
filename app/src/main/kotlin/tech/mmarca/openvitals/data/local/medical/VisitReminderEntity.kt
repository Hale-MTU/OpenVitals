package tech.mmarca.openvitals.data.local.medical

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * The reminder to book one planned visit, and how often the visit repeats. Health Connect holds
 * the visit and has no field for either. The lead and the day are null when there is no
 * reminder, and `repeat_months` when the visit does not repeat; a row with neither is removed,
 * and stays, so a sync does not bring it back. `notified_at_millis` is this phone's own and
 * never travels.
 */
@Entity(tableName = "visit_reminders")
data class VisitReminderEntity(
    @PrimaryKey @ColumnInfo(name = "visit_id") val visitId: String,
    @ColumnInfo(name = "lead_count") val leadCount: Int?,
    @ColumnInfo(name = "lead_unit") val leadUnit: String?,
    @ColumnInfo(name = "remind_on_epoch_day") val remindOnEpochDay: Long?,
    @ColumnInfo(name = "updated_at_millis") val updatedAtMillis: Long,
    @ColumnInfo(name = "notified_at_millis") val notifiedAtMillis: Long?,
    @ColumnInfo(name = "repeat_months") val repeatMonths: Int? = null,
)

@Dao
interface VisitReminderDao {
    @Query("SELECT * FROM visit_reminders ORDER BY visit_id")
    suspend fun all(): List<VisitReminderEntity>

    @Query("SELECT * FROM visit_reminders ORDER BY visit_id")
    fun observe(): Flow<List<VisitReminderEntity>>

    @Query("SELECT * FROM visit_reminders WHERE visit_id = :visitId LIMIT 1")
    suspend fun byId(visitId: String): VisitReminderEntity?

    @Upsert
    suspend fun upsert(reminder: VisitReminderEntity)

    @Query("UPDATE visit_reminders SET notified_at_millis = :atMillis WHERE visit_id IN (:visitIds)")
    suspend fun markNotified(visitIds: List<String>, atMillis: Long)
}
