package tech.mmarca.openvitals.data.mirror.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Heart rate by the minute, and the spans of it waiting to be built again. */
@Dao
interface MirrorHeartRateDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMinutes(rows: List<MirrorHeartRateMinuteEntity>)

    @Query("DELETE FROM mirror_heart_rate_minutes WHERE minute_millis >= :fromMillis AND minute_millis < :toMillis")
    suspend fun deleteMinutes(fromMillis: Long, toMillis: Long)

    @Query("DELETE FROM mirror_heart_rate_minutes")
    suspend fun clearMinutes()

    @Query("DELETE FROM mirror_heart_rate_days WHERE day_millis >= :fromMillis AND day_millis < :toMillis")
    suspend fun deleteDays(fromMillis: Long, toMillis: Long)

    /** The days of `[fromMillis, toMillis)`, whole UTC days, added up again from their minutes. */
    @Query(
        """
        INSERT INTO mirror_heart_rate_days (day_millis, origin_package, count, sum, min, max)
        SELECT (minute_millis / 86400000) * 86400000, origin_package, SUM(count), SUM(sum), MIN(min), MAX(max)
        FROM mirror_heart_rate_minutes
        WHERE minute_millis >= :fromMillis AND minute_millis < :toMillis
        GROUP BY 1, origin_package
        """,
    )
    suspend fun insertDaysFromMinutes(fromMillis: Long, toMillis: Long)

    @Query("DELETE FROM mirror_heart_rate_days")
    suspend fun clearDays()

    /** The days of `[fromMillis, toMillis)` added up as one bucket; none when they have no samples. */
    @Query(
        """
        SELECT 0 AS bucket, SUM(count) AS count, SUM(sum) AS sum, MIN(min) AS min, MAX(max) AS max,
               GROUP_CONCAT(DISTINCT origin_package) AS origins
        FROM mirror_heart_rate_days
        WHERE day_millis >= :fromMillis AND day_millis < :toMillis
        GROUP BY bucket
        """,
    )
    suspend fun daySpan(fromMillis: Long, toMillis: Long): List<MirrorHeartRateBucket>

    /**
     * The minutes of `[fromMillis, toMillis)` added up per bucket of [stepMillis] from [fromMillis];
     * a bucket without samples is absent.
     */
    @Query(
        """
        SELECT (minute_millis - :fromMillis) / :stepMillis AS bucket,
               SUM(count) AS count, SUM(sum) AS sum, MIN(min) AS min, MAX(max) AS max,
               GROUP_CONCAT(DISTINCT origin_package) AS origins
        FROM mirror_heart_rate_minutes
        WHERE minute_millis >= :fromMillis AND minute_millis < :toMillis
        GROUP BY bucket
        ORDER BY bucket
        """,
    )
    suspend fun buckets(fromMillis: Long, toMillis: Long, stepMillis: Long): List<MirrorHeartRateBucket>

    /**
     * Each quarter hour's minute means (all apps' samples of a minute together) in
     * `[fromMillis, toMillis)`: what a day's time-weighted average is built from.
     */
    @Query(
        """
        SELECT minute_millis / 900000 AS quarter, SUM(mean) AS sum_of_means, COUNT(*) AS minutes
        FROM (
            SELECT minute_millis, CAST(SUM(sum) AS REAL) / SUM(count) AS mean
            FROM mirror_heart_rate_minutes
            WHERE minute_millis >= :fromMillis AND minute_millis < :toMillis
            GROUP BY minute_millis
        )
        GROUP BY quarter
        """,
    )
    suspend fun quarterMeans(fromMillis: Long, toMillis: Long): List<MirrorHeartRateQuarterMeans>

    @Insert
    suspend fun markDirty(span: MirrorHeartRateDirtyEntity)

    /** The waiting span that reaches latest: the newest minutes are built first. */
    @Query("SELECT * FROM mirror_heart_rate_dirty ORDER BY to_millis DESC, id DESC LIMIT 1")
    suspend fun latestDirty(): MirrorHeartRateDirtyEntity?

    @Query("SELECT * FROM mirror_heart_rate_dirty WHERE from_millis < :toMillis AND to_millis > :fromMillis")
    suspend fun dirtyOverlapping(fromMillis: Long, toMillis: Long): List<MirrorHeartRateDirtyEntity>

    @Query("UPDATE mirror_heart_rate_dirty SET to_millis = :toMillis WHERE id = :id")
    suspend fun shortenDirty(id: Long, toMillis: Long)

    @Query("DELETE FROM mirror_heart_rate_dirty WHERE id = :id")
    suspend fun deleteDirty(id: Long)

    @Query("DELETE FROM mirror_heart_rate_dirty")
    suspend fun clearDirty()

    @Query("SELECT COUNT(*) FROM mirror_heart_rate_dirty")
    suspend fun dirtyCount(): Long
}
