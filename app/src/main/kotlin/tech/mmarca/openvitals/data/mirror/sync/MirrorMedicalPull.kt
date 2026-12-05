package tech.mmarca.openvitals.data.mirror.sync

import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.MirrorMetaEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorStateDao
import tech.mmarca.openvitals.data.mirror.db.inTransaction
import tech.mmarca.openvitals.data.mirror.read.toEntity
import tech.mmarca.openvitals.domain.model.MedicalCategory
import tech.mmarca.openvitals.domain.model.MedicalRecord
import tech.mmarca.openvitals.domain.model.MedicalRecordSource
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import tech.mmarca.openvitals.healthconnect.MedicalCategoryMapping
import tech.mmarca.openvitals.healthconnect.MedicalRecordsClient

/**
 * Brings the copy of the medical records level with Health Connect.
 *
 * Medical records have no change log. Each pull lists the data sources, one call, and reads again
 * only a source whose last-update time moved, or that has none to compare. A source gone from
 * Health Connect leaves the copy with its records. Everything is read again once a week, and
 * whenever the medical grants change, in case a deletion moved no time.
 *
 * What may be read: this app's own sources in every category while it holds the medical write
 * grant; any source in the categories it holds the read grant for.
 */
internal class MirrorMedicalPull(
    private val database: HealthMirrorDatabase,
    private val support: HealthConnectReaderSupport,
    private val source: MedicalRecordsClient,
    private val access: MirrorAccess,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val dao = database.medicalDao()
    private val state = database.stateDao()

    /** True once a pull has read every source the copy should hold. */
    suspend fun isCovered(): Boolean = isCovered(state)

    /** The number of sources read again. */
    suspend fun pull(): Int {
        if (!access.medicalAvailable()) {
            forgetAll()
            return 0
        }
        val readable = access.readableMedicalCategories()
        val canWrite = access.medicalWriteGranted()
        if (readable.isEmpty() && !canWrite) {
            // No medical grant at all: Health Connect refuses even the list of sources. Reads then
            // go to Health Connect too, so a medical screen gets the refusal and offers the grant.
            forgetAll()
            return 0
        }
        val grants = (readable.map { MedicalCategoryMapping.resourceType(it) }.sorted() + canWrite).joinToString(",")
        val lastFull = state.meta(MetaLastFull)?.toLongOrNull() ?: 0L
        val readAll = state.meta(MetaGrants) != grants || nowMillis() - lastFull > FullReadEveryMillis

        val current = guarded("getMedicalDataSources") { source.dataSources(emptyList()) }
        val held = dao.sources().associateBy { it.sourceId }
        val currentIds = current.map { it.id }.toSet()
        for (gone in held.keys - currentIds) {
            database.inTransaction {
                dao.deleteResourcesOf(gone)
                dao.deleteSource(gone)
            }
        }
        var reread = 0
        for (dataSource in current) {
            val categories = if (dataSource.packageName == access.ownPackage && canWrite) {
                MedicalCategory.entries.toSet()
            } else {
                readable
            }
            val before = held[dataSource.id]
            val updated = dataSource.lastDataUpdate?.toEpochMilli()
            val unchanged = before != null && updated != null && before.lastDataUpdateMillis == updated
            if (unchanged && !readAll) continue
            val records = categories.flatMap { readCategory(it, dataSource) }
            database.inTransaction {
                dao.deleteResourcesOf(dataSource.id)
                records.chunked(InsertChunk).forEach { chunk -> dao.putResources(chunk.map { it.toEntity() }) }
                dao.putSource(dataSource.toEntity())
            }
            reread++
        }
        state.putMeta(MirrorMetaEntity(MetaGrants, grants))
        if (readAll) state.putMeta(MirrorMetaEntity(MetaLastFull, nowMillis().toString()))
        state.putMeta(MirrorMetaEntity(MetaCovered, "1"))
        return reread
    }

    private suspend fun readCategory(category: MedicalCategory, dataSource: MedicalRecordSource): List<MedicalRecord> {
        val out = ArrayList<MedicalRecord>()
        var token: String? = null
        do {
            val page = guarded("readMedicalResources[${category.name}]") {
                source.readPage(category, setOf(dataSource.id), PageSize, token)
            }
            out += page.records
            token = page.nextPageToken
        } while (token != null)
        return out
    }

    private suspend fun forgetAll() {
        database.inTransaction {
            dao.clearResources()
            dao.clearSources()
            state.deleteMeta(MetaCovered)
        }
    }

    private suspend fun <T> guarded(operation: String, block: suspend () -> T): T =
        support.withHealthConnectOrThrow("mirrorMedical.$operation", block)

    companion object {
        suspend fun isCovered(state: MirrorStateDao): Boolean = state.meta(MetaCovered) == "1"

        private const val PageSize = 1_000
        private const val InsertChunk = 200
        private const val FullReadEveryMillis = 7L * 24 * 60 * 60 * 1000
        private const val MetaCovered = "medical_covered"
        private const val MetaGrants = "medical_grants"
        private const val MetaLastFull = "medical_last_full_millis"
    }
}
