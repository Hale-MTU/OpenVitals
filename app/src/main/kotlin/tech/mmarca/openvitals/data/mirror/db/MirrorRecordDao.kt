package tech.mmarca.openvitals.data.mirror.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * The records of the local copy.
 *
 * The SQL here must run on the SQLite of Android 8 (3.18): no `ON CONFLICT ... DO UPDATE`, no
 * window functions, no `RETURNING`. A list bound to `IN (...)` is at most [MaxBoundIds] long.
 */
@Dao
interface MirrorRecordDao {

    /** Adds the rows. A row with the same [MirrorRecordEntity.mirrorId] or `hc_id` is replaced. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rows: List<MirrorRecordEntity>)

    /**
     * Records of [type] that start in `[fromMillis, toMillis)`, oldest first, after the row at
     * ([afterMillis], [afterRowId]). Pass `Long.MIN_VALUE` and 0 for the first page.
     *
     * The cursor is also bound as the index's lower bound (`MAX`): with the `OR` alone, SQLite
     * starts every page at [fromMillis] and steps over each row of the pages before.
     */
    @Query(
        """
        SELECT * FROM mirror_records
        WHERE type = :type AND start_millis >= MAX(:fromMillis, :afterMillis) AND start_millis < :toMillis
          AND (start_millis > :afterMillis OR (start_millis = :afterMillis AND row_id > :afterRowId))
        ORDER BY start_millis ASC, row_id ASC
        LIMIT :limit
        """,
    )
    suspend fun pageAscending(
        type: Int,
        fromMillis: Long,
        toMillis: Long,
        afterMillis: Long,
        afterRowId: Long,
        limit: Int,
    ): List<MirrorRecordEntity>

    /** The same span, newest first, before the row at ([beforeMillis], [beforeRowId]), bound the same way. */
    @Query(
        """
        SELECT * FROM mirror_records
        WHERE type = :type AND start_millis >= :fromMillis AND start_millis <= MIN(:toMillis - 1, :beforeMillis)
          AND (start_millis < :beforeMillis OR (start_millis = :beforeMillis AND row_id < :beforeRowId))
        ORDER BY start_millis DESC, row_id DESC
        LIMIT :limit
        """,
    )
    suspend fun pageDescending(
        type: Int,
        fromMillis: Long,
        toMillis: Long,
        beforeMillis: Long,
        beforeRowId: Long,
        limit: Int,
    ): List<MirrorRecordEntity>

    /**
     * Records of [type] that start in `[earliestMillis, toMillis)` and end at or after [fromMillis]:
     * those that can hold a sample in `[fromMillis, toMillis)`, for a record no longer than the
     * reach back to [earliestMillis]. A record's last sample may sit on its end, and a record may
     * end where it starts. Oldest first, after the row at ([afterMillis], [afterRowId]).
     */
    @Query(
        """
        SELECT * FROM mirror_records
        WHERE type = :type AND start_millis >= MAX(:earliestMillis, :afterMillis) AND start_millis < :toMillis
          AND end_millis >= :fromMillis
          AND (start_millis > :afterMillis OR (start_millis = :afterMillis AND row_id > :afterRowId))
        ORDER BY start_millis ASC, row_id ASC
        LIMIT :limit
        """,
    )
    suspend fun overlappingAscending(
        type: Int,
        earliestMillis: Long,
        fromMillis: Long,
        toMillis: Long,
        afterMillis: Long,
        afterRowId: Long,
        limit: Int,
    ): List<MirrorRecordEntity>

    /** The Health Connect ids of the records of [type] that start in `[fromMillis, toMillis)`. */
    @Query(
        """
        SELECT hc_id FROM mirror_records
        WHERE type = :type AND start_millis >= :fromMillis AND start_millis < :toMillis AND hc_id IS NOT NULL
        """,
    )
    suspend fun hcIdsBetween(type: Int, fromMillis: Long, toMillis: Long): List<String>

    @Query("SELECT * FROM mirror_records WHERE mirror_id = :mirrorId")
    suspend fun byMirrorId(mirrorId: String): MirrorRecordEntity?

    /** The row the app knows by [id]: its id, Health Connect's, or the one it had before Health Connect took it. */
    @Query("SELECT * FROM mirror_records WHERE mirror_id = :id OR hc_id = :id OR local_id = :id LIMIT 1")
    suspend fun byAnyId(id: String): MirrorRecordEntity?

    @Query("SELECT * FROM mirror_records WHERE hc_id IN (:hcIds)")
    suspend fun byHcIds(hcIds: List<String>): List<MirrorRecordEntity>

    @Query("SELECT * FROM mirror_records WHERE type = :type AND client_record_id IN (:clientRecordIds)")
    suspend fun byClientRecordIds(type: Int, clientRecordIds: List<String>): List<MirrorRecordEntity>

    @Query("SELECT $KeyColumns FROM mirror_records WHERE mirror_id = :id OR hc_id = :id OR local_id = :id LIMIT 1")
    suspend fun keyByAnyId(id: String): MirrorRecordKey?

    @Query(
        """SELECT client_record_id FROM mirror_records
           WHERE type = :type AND origin_package = :origin AND client_record_id IN (:ids)
             AND start_millis >= :start AND start_millis < :end
             AND (hc_id IS NOT NULL OR (sync_state = 1 AND push_error IS NULL))""",
    )
    suspend fun importedIds(type: Int, origin: String, ids: List<String>, start: Long, end: Long): List<String>

    /** [byHcIds] without the records. */
    @Query("SELECT $KeyColumns FROM mirror_records WHERE hc_id IN (:hcIds)")
    suspend fun keysByHcIds(hcIds: List<String>): List<MirrorRecordKey>

    /** [byClientRecordIds] without the records. */
    @Query("SELECT $KeyColumns FROM mirror_records WHERE type = :type AND client_record_id IN (:clientRecordIds)")
    suspend fun keysByClientRecordIds(type: Int, clientRecordIds: List<String>): List<MirrorRecordKey>

    /** Removes the records Health Connect says are gone. Ids the copy never held are ignored. */
    @Query("DELETE FROM mirror_records WHERE hc_id IN (:hcIds)")
    suspend fun deleteByHcIds(hcIds: List<String>): Int

    @Query("DELETE FROM mirror_records WHERE mirror_id IN (:mirrorIds)")
    suspend fun deleteByMirrorIds(mirrorIds: List<String>): Int

    @Query("DELETE FROM mirror_records WHERE type = :type")
    suspend fun deleteType(type: Int): Int

    /** Removes what other apps wrote of [type], keeping this app's own records. */
    @Query("DELETE FROM mirror_records WHERE type = :type AND origin_package != :ownPackage")
    suspend fun deleteOthersOfType(type: Int, ownPackage: String): Int

    /** The earliest start of a record of [type], or null when the copy holds none. */
    @Query("SELECT MIN(start_millis) FROM mirror_records WHERE type = :type")
    suspend fun earliestStart(type: Int): Long?

    /** The latest end of a record of [type] starting at or after [sinceMillis], or null when none does. */
    @Query("SELECT MAX(end_millis) FROM mirror_records WHERE type = :type AND start_millis >= :sinceMillis")
    suspend fun latestEndSince(type: Int, sinceMillis: Long): Long?

    /** The latest start of a record of [type], or null when the copy holds none. */
    @Query("SELECT MAX(start_millis) FROM mirror_records WHERE type = :type")
    suspend fun latestStart(type: Int): Long?

    @Query("SELECT COUNT(*) FROM mirror_records WHERE type = :type")
    suspend fun countOfType(type: Int): Long

    @Query("SELECT COUNT(*) FROM mirror_records")
    suspend fun count(): Long

    /** Every row Health Connect already holds. Rows still waiting to be given to it stay. */
    @Query("DELETE FROM mirror_records WHERE sync_state = 0")
    suspend fun clearSynced()

    companion object {
        /** SQLite before 3.32 binds at most 999 values in one statement. */
        const val MaxBoundIds = 500

        /** The columns of [MirrorRecordKey]. */
        const val KeyColumns = "row_id, mirror_id, hc_id, type, start_millis, end_millis, origin_package, " +
            "client_record_id, client_record_version, sync_state, local_id, last_modified_millis"
    }
}
