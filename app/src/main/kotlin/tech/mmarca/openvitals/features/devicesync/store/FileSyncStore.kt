package tech.mmarca.openvitals.features.devicesync.store

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID

/** Wire type names of the files a phone can send. A phone that does not list them is never sent them. */
object FileSyncTypes {
    /** What files a phone holds and which kinds it takes. Sent first, alone. */
    const val INVENTORY = "FileInventory"
    const val MEDICAL_DOCUMENT = "MedicalDocumentFile"
    const val OFFLINE_MAP = "OfflineMapFile"
    const val ELEVATION_TILE = "ElevationTileFile"
    val kinds: List<String> = listOf(MEDICAL_DOCUMENT, OFFLINE_MAP, ELEVATION_TILE)
    val all: List<String> = listOf(INVENTORY) + kinds
}

/**
 * A file this phone holds: what it is called, and what the other phone needs to file it.
 * [identity] is what the inventories compare: the same file on both phones has the same one, and
 * it is cheap, so a large file is not hashed just to learn the other phone has it. [sha256], when
 * known already, saves hashing it before it is sent.
 */
class HeldFile(
    val file: File,
    val identity: String,
    val name: String,
    val meta: JsonObject = JsonObject(emptyMap()),
    val sha256: String? = null,
)

/** One kind of file: where this phone keeps them, and how it files one that arrives. */
interface SyncFileKind {
    val type: String

    suspend fun held(): List<HeldFile>

    /** Files [received] (whole, its hash checked) under [name]. False when it could not be filed. */
    suspend fun install(received: File, name: String, meta: JsonObject): Boolean
}

/**
 * Files between two phones, as records of their own types inside ordinary batches. An older phone
 * never lists these types, so it is never sent one, and the frames stay the ones it knows.
 *
 * Each phone first sends an inventory alone: the hashes of the files it holds and the kinds it
 * takes. It then waits, briefly, for the other phone's, and sends only the files of a kind the
 * other phone takes and does not hold. A phone that sends no inventory (it did not choose files)
 * gets no files. A file goes in pieces of [pieceBytes], one per batch, each written as it arrives
 * and the whole checked against its hash before it is filed; a link that drops mid-file starts
 * that file over next time.
 */
class FileSyncStore(
    private val kinds: List<SyncFileKind>,
    /** Where pieces gather until a file is whole. Asked only once a piece arrives. */
    private val incomingDirectory: () -> File,
    private val inventoryWaitMillis: Long = InventoryWaitMillis,
    private val pieceBytes: Int = PieceBytes,
) : SyncRecordStore {

    private class PeerInventory(val takes: Set<String>, val holds: Set<String>)

    private val peerInventory = CompletableDeferred<PeerInventory>()

    override fun readKeys(types: Set<String>): Flow<String> = emptyFlow()

    override fun readItemChunks(types: Set<String>, chunkSize: Int): Flow<List<SyncItem>> {
        if (FileSyncTypes.INVENTORY !in types) return emptyFlow()
        return flow {
            val mine = kinds.filter { it.type in types }
            val held = mine.associateWith { it.held() }
            emit(listOf(inventoryItem(takes = mine.map { it.type }, holds = held.values.flatten().map { it.identity })))
            val peer = withTimeoutOrNull(inventoryWaitMillis) { peerInventory.await() } ?: return@flow
            for ((kind, files) in held) {
                if (kind.type !in peer.takes) continue
                for (file in files) {
                    if (file.identity in peer.holds) continue
                    piecesOf(kind.type, file).forEach { emit(listOf(it)) }
                }
            }
        }
    }

    /**
     * For a reader that holds nothing and takes every kind: a backup file. Every held file is
     * then read out, with no inventory to wait for.
     */
    fun sendEverything() {
        peerInventory.complete(PeerInventory(takes = kinds.map { it.type }.toSet(), holds = emptySet()))
    }

    override suspend fun writeItems(items: List<SyncItem>): Set<String> {
        val landed = mutableSetOf<String>()
        for (item in items) {
            val ok = runCatching {
                if (item.recordType == FileSyncTypes.INVENTORY) receiveInventory(item) else receivePiece(item)
            }.getOrDefault(false)
            if (ok) landed += item.key
        }
        return landed
    }

    private fun inventoryItem(takes: List<String>, holds: List<String>) = SyncItem(
        key = "files|inventory|${UUID.randomUUID()}",
        recordType = FileSyncTypes.INVENTORY,
        payload = buildJsonObject {
            putJsonArray("takes") { takes.forEach { add(it) } }
            putJsonArray("holds") { holds.forEach { add(it) } }
        }.toString().toByteArray(Charsets.UTF_8),
    )

    private fun receiveInventory(item: SyncItem): Boolean {
        val json = Json.parseToJsonElement(item.payload.toString(Charsets.UTF_8)).jsonObject
        fun strings(key: String) = (json[key] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }.toSet()
        peerInventory.complete(PeerInventory(strings("takes"), strings("holds")))
        return true
    }

    /** A file as pieces: a header line (what it is, which piece of how many), then the bytes. */
    private fun piecesOf(type: String, held: HeldFile): Sequence<SyncItem> = sequence {
        val sha = held.sha256 ?: sha256Of(held.file)
        val size = held.file.length()
        val count = maxOf(1, ((size + pieceBytes - 1) / pieceBytes).toInt())
        RandomAccessFile(held.file, "r").use { input ->
            for (index in 0 until count) {
                val bytes = ByteArray(minOf(pieceBytes.toLong(), size - index.toLong() * pieceBytes).toInt().coerceAtLeast(0))
                input.readFully(bytes)
                val header = buildJsonObject {
                    put("sha", sha)
                    put("index", index)
                    put("count", count)
                    put("size", size)
                    put("name", held.name)
                    if (index == 0) put("meta", held.meta)
                }.toString().toByteArray(Charsets.UTF_8)
                yield(
                    SyncItem(
                        key = "files|$sha|$index",
                        recordType = type,
                        payload = header + Newline + bytes,
                    ),
                )
            }
        }
    }

    private suspend fun receivePiece(item: SyncItem): Boolean {
        val kind = kinds.firstOrNull { it.type == item.recordType } ?: return false
        val split = item.payload.indexOf(Newline)
        if (split < 0) return false
        val header = Json.parseToJsonElement(item.payload.copyOfRange(0, split).toString(Charsets.UTF_8)).jsonObject
        val bytes = item.payload.copyOfRange(split + 1, item.payload.size)
        val sha = header.getValue("sha").jsonPrimitive.content
        require(sha.matches(HexSha)) { "not a file hash" }
        val index = header.getValue("index").jsonPrimitive.int
        val count = header.getValue("count").jsonPrimitive.int
        val directory = incomingDirectory().apply { mkdirs() }
        val part = File(directory, "$sha.part")
        val metaFile = File(directory, "$sha.meta")
        if (index == 0) {
            part.writeBytes(bytes)
            metaFile.writeText((header["meta"] as? JsonObject ?: JsonObject(emptyMap())).toString())
        } else {
            // Pieces come in order. One missing means the file starts over next time.
            if (!part.exists() || part.length() != index.toLong() * pieceBytes) return false
            part.appendBytes(bytes)
        }
        if (index < count - 1) return true
        try {
            if (part.length() != header.getValue("size").jsonPrimitive.long || sha256Of(part) != sha) return false
            val meta = Json.parseToJsonElement(metaFile.readText()).jsonObject
            return kind.install(part, header.getValue("name").jsonPrimitive.content, meta)
        } finally {
            part.delete()
            metaFile.delete()
        }
    }

    companion object {
        /** Raw bytes per piece. In base64 inside a batch it stays under the 256 KB a batch carries. */
        const val PieceBytes = 180 * 1024

        /** How long a phone waits for the other's inventory before it sends no files. */
        const val InventoryWaitMillis = 30_000L

        private const val Newline: Byte = '\n'.code.toByte()

        /** True for the piece that completes its file: the one to count a file by. */
        fun isLastPiece(item: SyncItem): Boolean = runCatching {
            val header = Json.parseToJsonElement(item.payload.copyOfRange(0, item.payload.indexOf(Newline)).toString(Charsets.UTF_8)).jsonObject
            header.getValue("index").jsonPrimitive.int == header.getValue("count").jsonPrimitive.int - 1
        }.getOrDefault(false)

        private val HexSha = Regex("[0-9a-f]{64}")

        fun sha256Of(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
