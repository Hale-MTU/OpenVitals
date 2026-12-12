package tech.mmarca.openvitals.data.local.sleep

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * A note the user wrote on a sleep session, filed under the session's start. Health Connect
 * holds the session and lets an app change only its own records; the table holds nothing of the
 * session itself. An empty `text` is a removed note, and stays, so a sync does not bring it back.
 */
@Entity(tableName = "sleep_notes")
data class SleepNoteEntity(
    @PrimaryKey @ColumnInfo(name = "anchor_millis") val anchorMillis: Long,
    val text: String,
    @ColumnInfo(name = "updated_at_millis") val updatedAtMillis: Long,
)

@Dao
interface SleepNoteDao {
    /** The notes filed from [startMillis] up to, not including, [endMillis], removed ones included. */
    @Query("SELECT * FROM sleep_notes WHERE anchor_millis >= :startMillis AND anchor_millis < :endMillis ORDER BY anchor_millis")
    suspend fun between(startMillis: Long, endMillis: Long): List<SleepNoteEntity>

    @Query("SELECT * FROM sleep_notes WHERE anchor_millis = :anchorMillis LIMIT 1")
    suspend fun byAnchor(anchorMillis: Long): SleepNoteEntity?

    /** The edit times alone: enough to see that something changed without reading every note. */
    @Query("SELECT updated_at_millis FROM sleep_notes")
    fun observeEdits(): Flow<List<Long>>

    /** A replace, not an upsert: nothing hangs off a row, and a replace also runs on the JVM tests' SQLite. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replace(notes: List<SleepNoteEntity>)
}
