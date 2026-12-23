package tech.mmarca.openvitals.data.mirror.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

/** The writes the app made that Health Connect has not taken yet. */
@Dao
interface MirrorOutboxDao {

    /** Pending rows, oldest first. With [withErrors] false, the ones refused before are left out. */
    @Query(
        """
        SELECT * FROM mirror_records WHERE sync_state = 1 AND (:withErrors OR push_error IS NULL)
        ORDER BY row_id ASC LIMIT :limit
        """,
    )
    suspend fun pendingRows(withErrors: Boolean, limit: Int): List<MirrorRecordEntity>

    /** Health Connect took the row: it is known by [hcId] from now on, and its old id stays as an alias. */
    @Query(
        """
        UPDATE mirror_records SET sync_state = 0, push_error = NULL, hc_id = :hcId,
            local_id = CASE WHEN local_id IS NULL AND mirror_id != :hcId THEN mirror_id ELSE local_id END,
            mirror_id = :hcId
        WHERE mirror_id = :mirrorId
        """,
    )
    suspend fun markPushed(mirrorId: String, hcId: String)

    @Query("UPDATE mirror_records SET push_error = :error WHERE mirror_id IN (:mirrorIds)")
    suspend fun markRowError(mirrorIds: List<String>, error: Int)

    @Insert
    suspend fun addTombstones(tombstones: List<MirrorTombstoneEntity>)

    @Query(
        """
        SELECT * FROM mirror_tombstones WHERE (:withErrors OR push_error IS NULL)
        ORDER BY row_id ASC LIMIT :limit
        """,
    )
    suspend fun tombstones(withErrors: Boolean, limit: Int): List<MirrorTombstoneEntity>

    @Query("DELETE FROM mirror_tombstones WHERE row_id IN (:rowIds)")
    suspend fun removeTombstones(rowIds: List<Long>)

    @Query("UPDATE mirror_tombstones SET push_error = :error WHERE row_id IN (:rowIds)")
    suspend fun markTombstoneError(rowIds: List<Long>, error: Int)

    /** Which of [hcIds] are deleted here and not yet in Health Connect. */
    @Query("SELECT hc_id FROM mirror_tombstones WHERE hc_id IN (:hcIds)")
    suspend fun tombstonedHcIds(hcIds: List<String>): List<String>

    @Query("SELECT client_record_id FROM mirror_tombstones WHERE type = :type AND client_record_id IN (:clientRecordIds)")
    suspend fun tombstonedClientIds(type: Int, clientRecordIds: List<String>): List<String>

    @Query("SELECT COUNT(*) FROM mirror_records WHERE sync_state = 1")
    suspend fun pendingCount(): Int

    /** True while a record of one of [types] from the time of record [id], itself included, is not in Health Connect. */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM mirror_records AS own JOIN mirror_records AS waiting
                ON waiting.start_millis < own.end_millis AND waiting.end_millis > own.start_millis
            WHERE (own.mirror_id = :id OR own.hc_id = :id OR own.local_id = :id)
                AND waiting.sync_state = 1 AND waiting.type IN (:types)
        )
        """,
    )
    suspend fun isWaiting(id: String, types: List<Int>): Boolean

    @Query("SELECT COUNT(*) FROM mirror_tombstones")
    suspend fun tombstoneCount(): Int

    /** The record types of pending rows Health Connect refused for want of the write grant. */
    @Query(
        """
        SELECT DISTINCT type FROM mirror_records WHERE sync_state = 1 AND push_error = 1
        UNION SELECT DISTINCT type FROM mirror_tombstones WHERE push_error = 1
        """,
    )
    suspend fun typesWaitingForPermission(): List<Int>

    @Query("SELECT COUNT(*) FROM mirror_records WHERE sync_state = 1 AND push_error = 2")
    suspend fun refusedCount(): Int

    /** Gives up on the rows Health Connect refused: they leave the copy. */
    @Query("DELETE FROM mirror_records WHERE sync_state = 1 AND push_error = 2")
    suspend fun discardRefused(): Int

    @Query("DELETE FROM mirror_tombstones")
    suspend fun clearTombstones()
}
