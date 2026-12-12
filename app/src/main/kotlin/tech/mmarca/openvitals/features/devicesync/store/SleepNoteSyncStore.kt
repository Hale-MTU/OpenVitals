package tech.mmarca.openvitals.features.devicesync.store

import android.util.Log
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import tech.mmarca.openvitals.data.repository.contract.SleepNoteRepository
import tech.mmarca.openvitals.domain.model.SleepNote
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore

/** The wire type name of the notes written on sleep sessions. They live in Room; the sessions are Health Connect's. */
object SleepNoteSyncTypes {
    const val NOTE = "SleepNote"
    val all: List<String> = listOf(NOTE)
}

/**
 * The notes written on sleep sessions, between two phones. They are the app's own (Room), so no
 * grant is needed. A note names its session by the session's start, which a sync of the sessions
 * keeps, so it lands on the same night on the other phone.
 *
 * The newer edit wins, per anchor. A removed note travels as its mark, so the other phone removes
 * it too instead of sending it back. Only notes on sessions that start in the chosen range travel,
 * and this phone keeps only those.
 *
 * The comparison is made where the note is written and not in [accepts]: an older copy is then
 * counted as neither added nor refused.
 */
class SleepNoteSyncStore(
    private val repository: SleepNoteRepository,
    private val windowStart: Instant,
    private val windowEnd: Instant,
) : SyncRecordStore {

    override fun readKeys(types: Set<String>): Flow<String> = flow {
        if (SleepNoteSyncTypes.NOTE in types) notesInWindow().forEach { emit(sleepNoteKey(it)) }
    }

    override fun readItemChunks(types: Set<String>, chunkSize: Int): Flow<List<SyncItem>> = flow {
        if (SleepNoteSyncTypes.NOTE !in types) return@flow
        notesInWindow()
            .map { SyncItem(sleepNoteKey(it), SleepNoteSyncTypes.NOTE, encodeSleepNote(it)) }
            .chunked(chunkSize.coerceAtLeast(1))
            .forEach { emit(it) }
    }

    override fun accepts(item: SyncItem): Boolean =
        item.recordType == SleepNoteSyncTypes.NOTE && decodeSleepNote(item.payload)?.let { inWindow(it.anchor) } ?: true

    override suspend fun writeItems(items: List<SyncItem>): Set<String> {
        val written = mutableSetOf<String>()
        var unreadable = 0
        for (item in items) {
            try {
                val note = decodeSleepNote(item.payload)
                if (note == null) unreadable++ else if (repository.merge(note)) written += item.key
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                Log.w(TAG, "write failed for ${item.recordType}: ${failure::class.java.simpleName}")
            }
        }
        if (unreadable > 0) Log.w(TAG, "skipped $unreadable sleep notes this build cannot read")
        return written
    }

    private suspend fun notesInWindow(): List<SleepNote> = repository.allBetween(windowStart, windowEnd.plusMillis(1))

    private fun inWindow(anchor: Instant): Boolean = !anchor.isBefore(windowStart) && !anchor.isAfter(windowEnd)

    private companion object {
        const val TAG = "DeviceSync"
    }
}

/** One key per edit: the same note at the same edit is the same item on both phones, and a newer edit is a new item. */
internal fun sleepNoteKey(note: SleepNote): String =
    fingerprintOf(listOf("sleep-note", note.anchor.toEpochMilli(), note.updatedAt.toEpochMilli()))

/** What travels: the session's start, the text (empty for a removed note) and the edit time. */
internal fun encodeSleepNote(note: SleepNote): ByteArray = buildJsonObject {
    put("anchor", note.anchor.toEpochMilli())
    put("text", note.text)
    put("updatedAt", note.updatedAt.toEpochMilli())
}.toString().toByteArray(Charsets.UTF_8)

/** Null for a payload this build cannot read; the caller skips it. A missing text is unreadable, not a removal. */
internal fun decodeSleepNote(payload: ByteArray): SleepNote? {
    val json = runCatching { NoteJson.parseToJsonElement(payload.toString(Charsets.UTF_8)).jsonObject }.getOrNull() ?: return null
    val anchor = json.long("anchor")?.let(Instant::ofEpochMilli) ?: return null
    val updatedAt = json.long("updatedAt")?.let(Instant::ofEpochMilli) ?: return null
    val text = (json["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    return SleepNote(anchor, text, updatedAt)
}

private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()

private val NoteJson = Json { ignoreUnknownKeys = true }
