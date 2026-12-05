package tech.mmarca.openvitals.data.mirror.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * How far back the copy of one record type reaches.
 *
 * The copy is filled from now backwards. [coveredFromMillis] is the oldest moment it has reached:
 * every record of the type that starts at or after it is here. It is null before the first fill.
 * [complete] is set when the fill reached the oldest record Health Connect would give, so the
 * copy holds the whole type.
 */
@Entity(tableName = "mirror_type_state")
class MirrorTypeStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "type") val type: Int,
    @ColumnInfo(name = "covered_from_millis") val coveredFromMillis: Long?,
    @ColumnInfo(name = "complete") val complete: Boolean,
)

/**
 * A Health Connect changes token: the place in its change log the copy has read up to, for the
 * record types of one [groupKey]. [typeCodes] is those types, as `MirrorRecordType.code` joined by
 * commas, so a token asked for a different set is seen as out of date.
 *
 * A token belongs to the Health Connect of this phone. It means nothing on another.
 */
@Entity(tableName = "mirror_change_tokens")
class MirrorChangeTokenEntity(
    @PrimaryKey
    @ColumnInfo(name = "group_key") val groupKey: String,
    @ColumnInfo(name = "token") val token: String,
    @ColumnInfo(name = "type_codes") val typeCodes: String,
    @ColumnInfo(name = "issued_millis") val issuedMillis: Long,
)

/** One named fact about the copy as a whole: what it was filled under, when it last pulled. */
@Entity(tableName = "mirror_meta")
class MirrorMetaEntity(
    @PrimaryKey
    @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "value") val value: String,
)
