package tech.mmarca.openvitals.data.local.bodyenergy

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The Body Energy chain's cursor, one row under [BodyEnergyChainCursorKey]. The table is named for
 * the vitals daily cache that once kept its own cursors here; that cache went when the local copy
 * of Health Connect made it redundant (migration 20 -> 21), and the chain's row stayed.
 */
@Entity(tableName = "vitals_sync_cursors")
data class BodyEnergyCursorEntity(
    @PrimaryKey
    @ColumnInfo(name = "metric") val metric: String,
    @ColumnInfo(name = "changes_token") val changesToken: String?,
    @ColumnInfo(name = "last_full_sync_millis") val lastFullSyncMillis: Long?,
)
