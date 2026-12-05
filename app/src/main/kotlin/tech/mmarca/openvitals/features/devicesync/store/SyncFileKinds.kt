package tech.mmarca.openvitals.features.devicesync.store

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import tech.mmarca.openvitals.data.local.medical.MedicalDocumentDao
import tech.mmarca.openvitals.data.local.medical.MedicalDocumentEntity
import tech.mmarca.openvitals.data.local.medical.MedicalDocumentRecordEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorMedicalDao
import tech.mmarca.openvitals.domain.medical.FhirSourceGrouper
import tech.mmarca.openvitals.features.activity.elevation.ElevationTileRepository
import tech.mmarca.openvitals.features.activity.maps.OfflineMapRepository
import java.io.File
import java.util.UUID

/**
 * Medical documents kept from imports, with the records each one gave. A record is named on the
 * wire by its source's FHIR base address, type and id: the source's id is this phone's own, and
 * the records reach the other phone in its own source for the same address.
 */
class MedicalDocumentFileKind(
    private val documents: MedicalDocumentDao,
    private val directory: () -> File,
    private val sources: MirrorMedicalDao,
) : SyncFileKind {
    override val type = FileSyncTypes.MEDICAL_DOCUMENT

    override suspend fun held(): List<HeldFile> {
        val baseBySource = sources.sources().associate { it.sourceId to it.fhirBaseUri }
        val linksByDocument = documents.allLinks().groupBy { it.documentId }
        return documents.documentsWithCounts().mapNotNull { row ->
            val document = row.document
            val file = File(directory(), document.storedName).takeIf { it.isFile } ?: return@mapNotNull null
            HeldFile(
                file = file,
                identity = document.sha256,
                name = document.fileName,
                sha256 = document.sha256,
                meta = buildJsonObject {
                    put("id", document.id)
                    put("mime", document.mimeType)
                    put("imported", document.importedAtMillis)
                    put("source", document.sourceName)
                    putJsonArray("links") {
                        linksByDocument[document.id].orEmpty().forEach { link ->
                            val base = baseBySource[link.dataSourceId] ?: return@forEach
                            add(
                                buildJsonObject {
                                    put("base", base)
                                    put("type", link.resourceType)
                                    put("id", link.resourceId)
                                },
                            )
                        }
                    }
                },
            )
        }
    }

    override suspend fun install(received: File, name: String, meta: JsonObject): Boolean {
        val sha = FileSyncStore.sha256Of(received)
        if (documents.byHash(sha) != null) return true
        val extension = name.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 8 }
        val storedName = UUID.randomUUID().toString() + (extension?.let { ".$it" } ?: "")
        val folder = directory().apply { mkdirs() }
        received.copyTo(File(folder, storedName), overwrite = true)
        val id = meta.string("id")?.takeIf { documents.byId(it) == null } ?: UUID.randomUUID().toString()
        documents.insert(
            MedicalDocumentEntity(
                id = id,
                fileName = name,
                mimeType = meta.string("mime") ?: "application/octet-stream",
                sizeBytes = received.length(),
                sha256 = sha,
                importedAtMillis = (meta["imported"] as? JsonPrimitive)?.longOrNull ?: System.currentTimeMillis(),
                sourceName = meta.string("source"),
                storedName = storedName,
            ),
        )
        val ownSources = sources.sources()
        val links = (meta["links"] as? JsonArray).orEmpty().flatMap { element ->
            val link = element.jsonObject
            val base = link.string("base") ?: return@flatMap emptyList()
            val resourceType = link.string("type") ?: return@flatMap emptyList()
            val resourceId = link.string("id") ?: return@flatMap emptyList()
            ownSources.filter { FhirSourceGrouper.sameBase(it.fhirBaseUri, base) }
                .map { MedicalDocumentRecordEntity(id, it.sourceId, resourceType, resourceId) }
        }
        if (links.isNotEmpty()) documents.insertLinks(links)
        return true
    }
}

/** Offline map packs. The same pack on both phones is the same name and size. */
class OfflineMapFileKind(private val maps: OfflineMapRepository) : SyncFileKind {
    override val type = FileSyncTypes.OFFLINE_MAP

    override suspend fun held(): List<HeldFile> = maps.mapPacks().filter { it.file.isFile }.map { pack ->
        HeldFile(file = pack.file, identity = "map:${pack.originalFileName}:${pack.sizeBytes}", name = pack.originalFileName)
    }

    override suspend fun install(received: File, name: String, meta: JsonObject): Boolean {
        val identity = "map:$name:${received.length()}"
        if (held().any { it.identity == identity }) return true
        maps.importMapFile(name, received)
        return true
    }
}

/** Elevation tiles. The same tile on both phones is the same name and size. */
class ElevationTileFileKind(private val tiles: ElevationTileRepository) : SyncFileKind {
    override val type = FileSyncTypes.ELEVATION_TILE

    override suspend fun held(): List<HeldFile> = tiles.state.value.tiles.filter { it.file.isFile }.map { tile ->
        HeldFile(file = tile.file, identity = "tile:${tile.file.name}:${tile.sizeBytes}", name = tile.file.name)
    }

    override suspend fun install(received: File, name: String, meta: JsonObject): Boolean {
        tiles.importTileFile(name, received)
        return true
    }
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
