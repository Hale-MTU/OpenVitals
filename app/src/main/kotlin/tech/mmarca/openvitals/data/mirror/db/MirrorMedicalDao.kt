package tech.mmarca.openvitals.data.mirror.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface MirrorMedicalDao {

    @Query("SELECT * FROM mirror_medical_sources ORDER BY source_id")
    suspend fun sources(): List<MirrorMedicalSourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSource(source: MirrorMedicalSourceEntity)

    @Query("DELETE FROM mirror_medical_sources WHERE source_id = :sourceId")
    suspend fun deleteSource(sourceId: String)

    @Query("UPDATE mirror_medical_sources SET last_data_update_millis = NULL WHERE source_id = :sourceId")
    suspend fun markSourceChanged(sourceId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putResources(resources: List<MirrorMedicalResourceEntity>)

    @Query("DELETE FROM mirror_medical_resources WHERE source_id = :sourceId")
    suspend fun deleteResourcesOf(sourceId: String)

    @Query(
        """
        DELETE FROM mirror_medical_resources
        WHERE source_id = :sourceId AND resource_type = :resourceType AND resource_id = :resourceId
        """,
    )
    suspend fun deleteResource(sourceId: String, resourceType: String, resourceId: String)

    @Query(
        """
        SELECT * FROM mirror_medical_resources
        WHERE source_id = :sourceId AND resource_type = :resourceType AND resource_id = :resourceId
        """,
    )
    suspend fun resource(sourceId: String, resourceType: String, resourceId: String): MirrorMedicalResourceEntity?

    @Query(
        """
        SELECT * FROM mirror_medical_resources WHERE category = :category
        ORDER BY source_id, resource_type, resource_id LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun page(category: Int, limit: Int, offset: Int): List<MirrorMedicalResourceEntity>

    @Query(
        """
        SELECT * FROM mirror_medical_resources WHERE category = :category AND source_id IN (:sourceIds)
        ORDER BY source_id, resource_type, resource_id LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun pageOf(category: Int, sourceIds: List<String>, limit: Int, offset: Int): List<MirrorMedicalResourceEntity>

    @Query("SELECT COUNT(*) FROM mirror_medical_resources WHERE category = :category")
    suspend fun count(category: Int): Int

    @Query("SELECT COUNT(*) FROM mirror_medical_resources WHERE category = :category AND source_id IN (:sourceIds)")
    suspend fun countOf(category: Int, sourceIds: List<String>): Int

    @Query("DELETE FROM mirror_medical_resources")
    suspend fun clearResources()

    @Query("DELETE FROM mirror_medical_sources")
    suspend fun clearSources()
}
