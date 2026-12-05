package tech.mmarca.openvitals.data.mirror.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A Health Connect medical data source, kept locally. [lastDataUpdateMillis] is the moment
 * Health Connect said the source last changed when its records were copied; null means "copy
 * again", which is what a write through the app leaves behind.
 */
@Entity(tableName = "mirror_medical_sources")
class MirrorMedicalSourceEntity(
    @PrimaryKey
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "package_name") val packageName: String,
    @ColumnInfo(name = "fhir_base_uri") val fhirBaseUri: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "fhir_version") val fhirVersion: String,
    @ColumnInfo(name = "last_data_update_millis") val lastDataUpdateMillis: Long?,
)

/**
 * One FHIR resource, kept as Health Connect holds it. [category] is Health Connect's own number
 * for the medical category (`MedicalResource.MEDICAL_RESOURCE_TYPE_*`), which is stable where an
 * enum name under R8 is not. [json] is the resource exactly as stored.
 */
@Entity(
    tableName = "mirror_medical_resources",
    primaryKeys = ["source_id", "resource_type", "resource_id"],
    indices = [Index(value = ["category", "source_id"])],
)
class MirrorMedicalResourceEntity(
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "resource_type") val resourceType: String,
    @ColumnInfo(name = "resource_id") val resourceId: String,
    @ColumnInfo(name = "category") val category: Int,
    @ColumnInfo(name = "fhir_version") val fhirVersion: String,
    @ColumnInfo(name = "json") val json: String,
)
