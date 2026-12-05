package tech.mmarca.openvitals.data.mirror.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Heart rate by the minute: for each minute (epoch millis, a multiple of 60,000) and each app that
 * wrote samples in it, their count, sum, lowest and highest. Derived from the heart rate records of
 * `mirror_records` and built again from them whenever they change, so a statistic over a week or a
 * year is SQL over minutes instead of a decode of every sample.
 */
@Entity(tableName = "mirror_heart_rate_minutes", primaryKeys = ["minute_millis", "origin_package"])
class MirrorHeartRateMinuteEntity(
    @ColumnInfo(name = "minute_millis") val minuteMillis: Long,
    @ColumnInfo(name = "origin_package") val originPackage: String,
    @ColumnInfo(name = "count") val count: Long,
    @ColumnInfo(name = "sum") val sum: Long,
    @ColumnInfo(name = "min") val min: Long,
    @ColumnInfo(name = "max") val max: Long,
)

/**
 * Minutes `[from_millis, to_millis)` of `mirror_heart_rate_minutes` that a change to the records
 * has made untrustworthy until they are built again. Written in the transaction of the change.
 */
@Entity(tableName = "mirror_heart_rate_dirty")
class MirrorHeartRateDirtyEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "from_millis") val fromMillis: Long,
    @ColumnInfo(name = "to_millis") val toMillis: Long,
)

/** One bucket of minutes: what [MirrorHeartRateDao.buckets] adds up. */
class MirrorHeartRateBucket(
    @ColumnInfo(name = "bucket") val bucket: Long,
    @ColumnInfo(name = "count") val count: Long,
    @ColumnInfo(name = "sum") val sum: Long,
    @ColumnInfo(name = "min") val min: Long,
    @ColumnInfo(name = "max") val max: Long,
    /** The apps behind the bucket, comma-separated. */
    @ColumnInfo(name = "origins") val origins: String,
)

/** A quarter hour's minute means: their sum and how many minutes had samples. */
class MirrorHeartRateQuarterMeans(
    @ColumnInfo(name = "quarter") val quarter: Long,
    @ColumnInfo(name = "sum_of_means") val sumOfMeans: Double,
    @ColumnInfo(name = "minutes") val minutes: Long,
)
