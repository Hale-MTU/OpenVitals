package tech.mmarca.openvitals.data.mirror.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface MirrorAggregateDao {

    @Query(
        """
        SELECT * FROM mirror_aggregate_buckets
        WHERE request_key = :requestKey AND bucket_key >= :fromKey AND bucket_key < :toKey
        """,
    )
    suspend fun buckets(requestKey: String, fromKey: Long, toKey: Long): List<MirrorAggregateBucketEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(rows: List<MirrorAggregateBucketEntity>)

    /** Marks the buckets a changed record of [typeCode] in `[fromMillis, toMillis)` falls in. */
    @Query(
        """
        UPDATE mirror_aggregate_buckets SET stale = 1
        WHERE stale = 0 AND start_millis < :toMillis AND end_millis > :fromMillis
          AND type_codes LIKE '%,' || :typeCode || ',%'
        """,
    )
    suspend fun markStale(typeCode: Int, fromMillis: Long, toMillis: Long): Int

    /**
     * Marks the buckets still open when they were fetched: one that reached up to the moment it
     * was asked, like today's, holds what had arrived by then.
     */
    @Query("UPDATE mirror_aggregate_buckets SET stale = 1 WHERE stale = 0 AND end_millis > fetched_millis - :slackMillis")
    suspend fun markOpenStale(slackMillis: Long): Int

    @Query("DELETE FROM mirror_aggregate_buckets WHERE fetched_millis < :beforeMillis")
    suspend fun deleteFetchedBefore(beforeMillis: Long): Int

    @Query("DELETE FROM mirror_aggregate_buckets")
    suspend fun clear()
}
