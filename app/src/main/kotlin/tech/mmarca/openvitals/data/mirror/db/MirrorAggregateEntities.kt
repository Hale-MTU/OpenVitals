package tech.mmarca.openvitals.data.mirror.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * One bucket of a Health Connect aggregate, kept as Health Connect answered it.
 *
 * Health Connect's totals are not sums of the records: it drops what one app duplicates of
 * another by the priority set in its settings, which apps cannot read, it shares a record across
 * the buckets it spans, and it adds a basal baseline to total calories. So the copy keeps its
 * answers. [requestKey] is the shape of the request (the metrics and the bucket length) and
 * [bucketKey] where the bucket starts: epoch millis, or for a calendar period the local start as
 * epoch seconds at UTC.
 *
 * [startMillis] and [endMillis] are the instants the bucket covers, widened for a local period, so
 * a changed record marks the buckets it falls in [stale]. [typeCodes] are the record types behind
 * the metrics, `,1,4,` style. [returned] is false for a bucket Health Connect left out of its
 * answer, which is how it says "no data". [valuesBlob] is the metrics' values, see
 * `MirrorAggregateValues`.
 */
@Entity(
    tableName = "mirror_aggregate_buckets",
    primaryKeys = ["request_key", "bucket_key"],
    indices = [Index(value = ["start_millis", "end_millis"])],
)
class MirrorAggregateBucketEntity(
    @ColumnInfo(name = "request_key") val requestKey: String,
    @ColumnInfo(name = "bucket_key") val bucketKey: Long,
    @ColumnInfo(name = "start_millis") val startMillis: Long,
    @ColumnInfo(name = "end_millis") val endMillis: Long,
    @ColumnInfo(name = "type_codes") val typeCodes: String,
    @ColumnInfo(name = "returned") val returned: Boolean,
    @ColumnInfo(name = "values_blob", typeAffinity = ColumnInfo.BLOB) val valuesBlob: ByteArray,
    @ColumnInfo(name = "origins") val origins: String,
    @ColumnInfo(name = "fetched_millis") val fetchedMillis: Long,
    @ColumnInfo(name = "stale") val stale: Boolean,
)
