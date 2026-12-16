package tech.mmarca.openvitals.data.mirror.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One Health Connect record, kept locally.
 *
 * The columns are what every record has and what the copy searches on: its type, when it is, and
 * the metadata Health Connect put on it. The values of the record are in [payload], in the format
 * of `MirrorRecordCodec`; [payloadVersion] says which layout.
 *
 * [mirrorId] is the id the app knows the record by. For a record read from Health Connect it is
 * Health Connect's own id, and [hcId] holds the same. [type] is `MirrorRecordType.code`.
 *
 * A range read matches on [startMillis], as Health Connect's does, so that is what is indexed.
 *
 * A record written in the app is stored here first, [syncState] pending, with an id of its own in
 * [mirrorId] and no [hcId]. When Health Connect takes it, the row is known by Health Connect's id
 * like every other, and the first id stays in [localId], so a record has one id wherever it is
 * read from and an id handed out before still finds it.
 */
@Entity(
    tableName = "mirror_records",
    indices = [
        Index(value = ["mirror_id"], unique = true),
        Index(value = ["hc_id"], unique = true),
        Index(value = ["type", "start_millis"]),
        Index(value = ["type", "client_record_id"]),
        Index(value = ["sync_state"]),
        Index(value = ["local_id"]),
    ],
)
class MirrorRecordEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "row_id") val rowId: Long = 0,
    @ColumnInfo(name = "mirror_id") val mirrorId: String,
    @ColumnInfo(name = "hc_id") val hcId: String?,
    @ColumnInfo(name = "type") val type: Int,
    @ColumnInfo(name = "start_millis") val startMillis: Long,
    @ColumnInfo(name = "end_millis") val endMillis: Long,
    @ColumnInfo(name = "start_offset_seconds") val startOffsetSeconds: Int?,
    @ColumnInfo(name = "end_offset_seconds") val endOffsetSeconds: Int?,
    @ColumnInfo(name = "origin_package") val originPackage: String,
    @ColumnInfo(name = "last_modified_millis") val lastModifiedMillis: Long,
    @ColumnInfo(name = "client_record_id") val clientRecordId: String?,
    @ColumnInfo(name = "client_record_version") val clientRecordVersion: Long,
    @ColumnInfo(name = "recording_method") val recordingMethod: Int,
    @ColumnInfo(name = "device_type") val deviceType: Int?,
    @ColumnInfo(name = "device_manufacturer") val deviceManufacturer: String?,
    @ColumnInfo(name = "device_model") val deviceModel: String?,
    @ColumnInfo(name = "payload_version") val payloadVersion: Int,
    @ColumnInfo(name = "payload", typeAffinity = ColumnInfo.BLOB) val payload: ByteArray,
    /** [SyncState.Synced], or [SyncState.Pending]: written here and not yet taken by Health Connect. */
    @ColumnInfo(name = "sync_state", defaultValue = "0") val syncState: Int = SyncState.Synced,
    /** Why Health Connect did not take a pending row the last time it was offered, or null. See [PushError]. */
    @ColumnInfo(name = "push_error") val pushError: Int? = null,
    /**
     * The id a record written in the app had before Health Connect took it. The row is then known
     * by Health Connect's id like every other, and this one still finds it.
     */
    @ColumnInfo(name = "local_id") val localId: String? = null,
)

/** Stored values of [MirrorRecordEntity.syncState]. */
object SyncState {
    const val Synced = 0
    const val Pending = 1
}

/** Stored values of a push error. */
object PushError {
    /** The app does not hold the write grant for the type. Offered again when it may be. */
    const val Permission = 1

    /** Health Connect refused the record itself. */
    const val Refused = 2
}

/**
 * A row of [MirrorRecordEntity] without its record: what matching a row and marking its span need.
 * Read where the payload would only be loaded to be thrown away.
 */
class MirrorRecordKey(
    @ColumnInfo(name = "row_id") val rowId: Long,
    @ColumnInfo(name = "mirror_id") val mirrorId: String,
    @ColumnInfo(name = "hc_id") val hcId: String?,
    @ColumnInfo(name = "type") val type: Int,
    @ColumnInfo(name = "start_millis") val startMillis: Long,
    @ColumnInfo(name = "end_millis") val endMillis: Long,
    @ColumnInfo(name = "origin_package") val originPackage: String,
    @ColumnInfo(name = "client_record_id") val clientRecordId: String?,
    @ColumnInfo(name = "client_record_version") val clientRecordVersion: Long,
    @ColumnInfo(name = "sync_state") val syncState: Int,
    @ColumnInfo(name = "local_id") val localId: String?,
    @ColumnInfo(name = "last_modified_millis") val lastModifiedMillis: Long,
)
