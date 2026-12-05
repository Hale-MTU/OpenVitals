package tech.mmarca.openvitals.data.mirror.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A record deleted in the app that Health Connect still holds: by its Health Connect id, or by the
 * client id this app gave it. Its row is gone from `mirror_records` at once; this stays until the
 * outbox has deleted it in Health Connect, and keeps a pull from bringing the record back.
 */
@Entity(
    tableName = "mirror_tombstones",
    indices = [Index(value = ["hc_id"]), Index(value = ["type", "client_record_id"])],
)
class MirrorTombstoneEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "row_id") val rowId: Long = 0,
    @ColumnInfo(name = "type") val type: Int,
    @ColumnInfo(name = "hc_id") val hcId: String?,
    @ColumnInfo(name = "client_record_id") val clientRecordId: String?,
    @ColumnInfo(name = "created_millis") val createdMillis: Long,
    @ColumnInfo(name = "push_error") val pushError: Int? = null,
)
