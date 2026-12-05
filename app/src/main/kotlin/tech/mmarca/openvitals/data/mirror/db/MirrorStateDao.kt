package tech.mmarca.openvitals.data.mirror.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** What the local copy knows about itself: how far each type reaches, the change tokens, a few facts. */
@Dao
interface MirrorStateDao {

    @Query("SELECT * FROM mirror_type_state")
    suspend fun typeStates(): List<MirrorTypeStateEntity>

    @Query("SELECT * FROM mirror_type_state WHERE type = :type")
    suspend fun typeState(type: Int): MirrorTypeStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTypeState(state: MirrorTypeStateEntity)

    @Query("DELETE FROM mirror_type_state WHERE type = :type")
    suspend fun deleteTypeState(type: Int)

    @Query("SELECT * FROM mirror_change_tokens")
    suspend fun changeTokens(): List<MirrorChangeTokenEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putChangeToken(token: MirrorChangeTokenEntity)

    @Query("DELETE FROM mirror_change_tokens WHERE group_key = :groupKey")
    suspend fun deleteChangeToken(groupKey: String)

    @Query("SELECT value FROM mirror_meta WHERE `key` = :key")
    suspend fun meta(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(entry: MirrorMetaEntity)

    @Query("DELETE FROM mirror_meta WHERE `key` = :key")
    suspend fun deleteMeta(key: String)

    @Query("DELETE FROM mirror_type_state")
    suspend fun clearTypeStates()

    @Query("DELETE FROM mirror_change_tokens")
    suspend fun clearChangeTokens()

    @Query("DELETE FROM mirror_meta")
    suspend fun clearMeta()
}
