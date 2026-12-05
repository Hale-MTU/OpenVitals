package tech.mmarca.openvitals.data.mirror.read

import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.MirrorMedicalDao
import tech.mmarca.openvitals.data.mirror.db.MirrorMedicalResourceEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorMedicalSourceEntity
import tech.mmarca.openvitals.data.mirror.db.inTransaction
import tech.mmarca.openvitals.domain.model.MedicalCategory
import tech.mmarca.openvitals.domain.model.MedicalRecord
import tech.mmarca.openvitals.domain.model.MedicalRecordPage
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import tech.mmarca.openvitals.domain.model.MedicalRecordSource
import tech.mmarca.openvitals.healthconnect.MedicalCategoryMapping
import tech.mmarca.openvitals.healthconnect.MedicalRecordsClient
import tech.mmarca.openvitals.healthconnect.requireHealthConnectAllowed
import java.time.Instant

/**
 * Health Connect's medical records as the reader and writer see them, read from the local copy
 * once it has been filled ([isCovered]), and from [source] before that.
 *
 * A write goes to [source], and what Health Connect returns is copied at once. The source it
 * went to is marked changed, so the next pull reads it again and takes Health Connect's word.
 */
internal class MirrorMedicalRecordsClient(
    private val source: MedicalRecordsClient,
    private val database: HealthMirrorDatabase,
    private val isCovered: suspend () -> Boolean,
) : MedicalRecordsClient {

    private val dao: MirrorMedicalDao = database.medicalDao()

    override suspend fun dataSources(packageNames: List<String>): List<MedicalRecordSource> {
        if (!isCovered()) return fromSource { source.dataSources(packageNames) }
        return dao.sources()
            .filter { packageNames.isEmpty() || it.packageName in packageNames }
            .map { it.toSource() }
    }

    override suspend fun readPage(
        category: MedicalCategory,
        sourceIds: Set<String>,
        pageSize: Int,
        pageToken: String?,
    ): MedicalRecordPage {
        if (pageToken != null && !pageToken.startsWith(TokenPrefix)) {
            return fromSource { source.readPage(category, sourceIds, pageSize, pageToken) }
        }
        if (pageToken == null && !isCovered()) return fromSource { source.readPage(category, sourceIds, pageSize, null) }
        val code = MedicalCategoryMapping.resourceType(category)
        val offset = pageToken?.removePrefix(TokenPrefix)?.toInt() ?: 0
        val ids = sourceIds.toList()
        val total = if (ids.isEmpty()) dao.count(code) else dao.countOf(code, ids)
        val rows = if (ids.isEmpty()) dao.page(code, pageSize, offset) else dao.pageOf(code, ids, pageSize, offset)
        val next = offset + rows.size
        return MedicalRecordPage(
            records = rows.mapNotNull { it.toRecord() },
            nextPageToken = if (next < total) "$TokenPrefix$next" else null,
            remainingCount = total - next,
        )
    }

    override suspend fun readByIds(refs: List<MedicalRecordRef>): List<MedicalRecord> {
        if (!isCovered()) return fromSource { source.readByIds(refs) }
        return refs.mapNotNull { dao.resource(it.dataSourceId, it.resourceType, it.resourceId)?.toRecord() }
    }

    override suspend fun createDataSource(
        fhirBaseUri: String,
        displayName: String,
        fhirVersion: String,
    ): MedicalRecordSource =
        source.createDataSource(fhirBaseUri, displayName, fhirVersion).also { created ->
            dao.putSource(created.toEntity(lastDataUpdateMillis = null))
        }

    override suspend fun upsert(dataSourceId: String, fhirVersion: String, jsons: List<String>): List<MedicalRecord> =
        source.upsert(dataSourceId, fhirVersion, jsons).also { written ->
            database.inTransaction {
                dao.putResources(written.map { it.toEntity() })
                dao.markSourceChanged(dataSourceId)
            }
        }

    override suspend fun delete(refs: List<MedicalRecordRef>) {
        source.delete(refs)
        database.inTransaction {
            refs.forEach { dao.deleteResource(it.dataSourceId, it.resourceType, it.resourceId) }
            refs.map { it.dataSourceId }.distinct().forEach { dao.markSourceChanged(it) }
        }
    }

    override suspend fun deleteDataSource(id: String) {
        source.deleteDataSource(id)
        database.inTransaction {
            dao.deleteResourcesOf(id)
            dao.deleteSource(id)
        }
    }

    private suspend fun <R> fromSource(call: suspend () -> R): R {
        requireHealthConnectAllowed()
        return call()
    }

    companion object {
        const val TokenPrefix = "mirror:"
    }
}

internal fun MirrorMedicalSourceEntity.toSource() = MedicalRecordSource(
    id = sourceId,
    packageName = packageName,
    fhirBaseUri = fhirBaseUri,
    displayName = displayName,
    fhirVersion = fhirVersion,
    lastDataUpdate = lastDataUpdateMillis?.let(Instant::ofEpochMilli),
)

internal fun MedicalRecordSource.toEntity(lastDataUpdateMillis: Long? = lastDataUpdate?.toEpochMilli()) =
    MirrorMedicalSourceEntity(
        sourceId = id,
        packageName = packageName,
        fhirBaseUri = fhirBaseUri,
        displayName = displayName,
        fhirVersion = fhirVersion,
        lastDataUpdateMillis = lastDataUpdateMillis,
    )

/** Null for a category this build does not know, as Health Connect's own reads drop it. */
internal fun MirrorMedicalResourceEntity.toRecord(): MedicalRecord? {
    val category = MedicalCategoryMapping.category(category) ?: return null
    return MedicalRecord(MedicalRecordRef(sourceId, resourceType, resourceId), category, fhirVersion, json)
}

internal fun MedicalRecord.toEntity() = MirrorMedicalResourceEntity(
    sourceId = ref.dataSourceId,
    resourceType = ref.resourceType,
    resourceId = ref.resourceId,
    category = MedicalCategoryMapping.resourceType(category),
    fhirVersion = fhirVersion,
    json = json,
)
