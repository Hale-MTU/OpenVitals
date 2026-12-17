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

    /**
     * Marks the buckets a changed record of [typeCode] in `[fromMillis, toMillis)` falls in. A bucket
     * still open when it was fetched (reaching within [openSlackMillis] of that moment, like today's
     * up to "now") stands for every later "now" too, so a record after its end falls in it as well.
     */
    @Query(
        """
        UPDATE mirror_aggregate_buckets SET stale = 1
        WHERE stale = 0 AND start_millis < :toMillis
          AND (end_millis > :fromMillis OR end_millis > fetched_millis - :openSlackMillis)
          AND type_codes LIKE '%,' || :typeCode || ',%'
        """,
    )
    suspend fun markStale(typeCode: Int, fromMillis: Long, toMillis: Long, openSlackMillis: Long): Int

    /** Marks the buckets of [typeCode] fetched at [sinceMillis] or later, wherever they are. */
    @Query(
        """
        UPDATE mirror_aggregate_buckets SET stale = 1
        WHERE stale = 0 AND fetched_millis >= :sinceMillis
          AND type_codes LIKE '%,' || :typeCode || ',%'
        """,
    )
    suspend fun markFetchedSinceStale(typeCode: Int, sinceMillis: Long): Int

    /** Marks the buckets of [typeCode] still open when they were fetched. */
    @Query(
        """
        UPDATE mirror_aggregate_buckets SET stale = 1
        WHERE stale = 0 AND end_millis > fetched_millis - :slackMillis
          AND type_codes LIKE '%,' || :typeCode || ',%'
        """,
    )
    suspend fun markOpenStale(slackMillis: Long, typeCode: Int): Int

    @Query("DELETE FROM mirror_aggregate_buckets WHERE fetched_millis < :beforeMillis")
    suspend fun deleteFetchedBefore(beforeMillis: Long): Int

    @Query("DELETE FROM mirror_aggregate_buckets")
    suspend fun clear()
}
