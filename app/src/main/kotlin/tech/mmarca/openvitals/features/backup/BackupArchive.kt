package tech.mmarca.openvitals.features.backup

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncKeyHash
import tech.mmarca.openvitals.features.devicesync.protocol.SyncKeyHasher
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore
import tech.mmarca.openvitals.features.devicesync.store.FileSyncStore
import tech.mmarca.openvitals.features.devicesync.store.FileSyncTypes

/**
 * A backup is phone sync with a file for the other phone. Exporting reads the stores the way a
 * sync's sender does and writes each batch to the file; restoring reads the file the way a
 * sync's receiver takes batches: what this phone already holds is left, the rest is written.
 * So a restore merges, and a second one adds nothing.
 */

/** What a restore did with one record type. */
data class BackupTypeTally(
    val added: Int = 0,
    /** Already on this phone, or twice in the file. */
    val alreadyHere: Int = 0,
    /** Not written: a type this phone cannot take, a record the store refused, or a write that failed. */
    val notRestored: Int = 0,
)

/** What a backup holds: its manifest and, by record type, how many things. Files count once each. */
class BackupContents(val manifest: BackupManifest, val countsByType: Map<String, Int>)

/** Records per batch. The stores cap a batch by bytes as well. */
private const val BatchSize = 500

/**
 * A file's inventory is plumbing and a file travels in pieces: neither is a thing the user
 * has. A file counts once, at the piece that completes it.
 */
internal fun countsAsOne(item: SyncItem): Boolean = when (item.recordType) {
    FileSyncTypes.INVENTORY -> false
    in FileSyncTypes.kinds -> FileSyncStore.isLastPiece(item)
    else -> true
}

/**
 * Writes everything of [types] to [writer] and closes it. Returns what went in, by record type.
 * Blocking writes: call it off the main thread.
 */
suspend fun exportBackup(
    store: SyncRecordStore,
    /** The file store inside [store], when files go in. */
    files: FileSyncStore?,
    types: Set<String>,
    writer: BackupWriter,
    onProgress: (Int) -> Unit = {},
): Map<String, Int> {
    // Nobody answers a file's inventory, so the file store is told the reader holds nothing.
    if (FileSyncTypes.INVENTORY in types) files?.sendEverything()
    val counts = linkedMapOf<String, Int>()
    var total = 0
    store.readItemChunks(types, BatchSize).collect { chunk ->
        currentCoroutineContext().ensureActive()
        writer.writeBatch(chunk)
        for (item in chunk) {
            if (!countsAsOne(item)) continue
            counts[item.recordType] = (counts[item.recordType] ?: 0) + 1
            total += 1
        }
        onProgress(total)
    }
    writer.finish()
    return counts
}

/**
 * Reads [reader] to its end without writing anything. It returns only when every chunk opened
 * and the file is whole, so a restore that starts after it starts from a file known to be good.
 */
suspend fun readBackupContents(reader: BackupReader, onProgress: (Int) -> Unit = {}): BackupContents {
    val counts = linkedMapOf<String, Int>()
    var total = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val items = reader.nextBatch() ?: break
        for (item in items) {
            if (!countsAsOne(item)) continue
            counts[item.recordType] = (counts[item.recordType] ?: 0) + 1
            total += 1
        }
        onProgress(total)
    }
    return BackupContents(reader.manifest, counts)
}

/**
 * Writes what [reader] holds into [store]. Only [types] are taken; with [rewriteExisting] a
 * record this phone already holds is written again as the backup has it.
 */
suspend fun restoreBackup(
    reader: BackupReader,
    store: SyncRecordStore,
    types: Set<String>,
    rewriteExisting: Boolean,
    onProgress: (Int) -> Unit = {},
): Map<String, BackupTypeTally> {
    val hasher = SyncKeyHasher()
    val seen = HashSet<SyncKeyHash>()
    // What this phone holds, so a record it has is a lookup and not a write.
    if (!rewriteExisting) store.readKeys(types).collect { key -> seen += hasher.hash(key) }
    val tallies = linkedMapOf<String, BackupTypeTally>()
    fun tally(item: SyncItem, change: (BackupTypeTally) -> BackupTypeTally) {
        if (countsAsOne(item)) tallies[item.recordType] = change(tallies[item.recordType] ?: BackupTypeTally())
    }
    var processed = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val items = reader.nextBatch() ?: break
        val fresh = mutableListOf<SyncItem>()
        for (item in items) {
            if (item.recordType == FileSyncTypes.INVENTORY) continue
            if (item.recordType !in types || !store.accepts(item)) {
                tally(item) { it.copy(notRestored = it.notRestored + 1) }
                continue
            }
            if (seen.add(hasher.hash(item.key))) fresh += item else tally(item) { it.copy(alreadyHere = it.alreadyHere + 1) }
        }
        val written = if (fresh.isEmpty()) emptySet() else store.writeItems(fresh)
        for (item in fresh) {
            tally(item) { if (item.key in written) it.copy(added = it.added + 1) else it.copy(notRestored = it.notRestored + 1) }
        }
        processed += items.count(::countsAsOne)
        onProgress(processed)
    }
    return tallies
}
