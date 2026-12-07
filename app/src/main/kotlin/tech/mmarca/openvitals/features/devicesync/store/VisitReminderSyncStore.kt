package tech.mmarca.openvitals.features.devicesync.store

import android.util.Log
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import tech.mmarca.openvitals.data.repository.contract.VisitReminderRepository
import tech.mmarca.openvitals.domain.medical.ReminderLeadUnit
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.VisitReminderLead
import tech.mmarca.openvitals.domain.medical.VisitRepeats
import tech.mmarca.openvitals.domain.medical.string
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore

/** The wire type name of the reminders to book planned visits. They live in Room; the visits are medical records. */
object VisitReminderSyncTypes {
    const val REMINDER = "VisitReminder"
    val all: List<String> = listOf(REMINDER)
}

/**
 * The reminders to book planned visits, and how often visits repeat, between two phones. They
 * are the app's own (Room), so no grant is needed. A row names its visit by the visit's id, which
 * a sync of the medical records keeps.
 *
 * The newer edit wins, per visit. A removed row travels as its mark, so the other phone
 * removes it too instead of sending it back. Whether a phone has shown a reminder is that
 * phone's own: both phones remind. The dates chosen for the sync do not apply, as a reminder
 * lies ahead.
 *
 * The comparison is made where the row is written and not in [accepts]: an older copy is then
 * counted as neither added nor refused.
 */
class VisitReminderSyncStore(private val repository: VisitReminderRepository) : SyncRecordStore {

    override fun readKeys(types: Set<String>): Flow<String> = flow {
        if (VisitReminderSyncTypes.REMINDER in types) repository.all().forEach { emit(visitReminderKey(it)) }
    }

    override fun readItemChunks(types: Set<String>, chunkSize: Int): Flow<List<SyncItem>> = flow {
        if (VisitReminderSyncTypes.REMINDER !in types) return@flow
        repository.all()
            .map { SyncItem(visitReminderKey(it), VisitReminderSyncTypes.REMINDER, encodeVisitReminder(it)) }
            .chunked(chunkSize.coerceAtLeast(1))
            .forEach { emit(it) }
    }

    override fun accepts(item: SyncItem): Boolean = item.recordType == VisitReminderSyncTypes.REMINDER

    override suspend fun writeItems(items: List<SyncItem>): Set<String> {
        val written = mutableSetOf<String>()
        var unreadable = 0
        for (item in items) {
            try {
                val reminder = decodeVisitReminder(item.payload)
                if (reminder == null) unreadable++ else if (repository.merge(reminder)) written += item.key
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                Log.w(TAG, "write failed for ${item.recordType}: ${failure::class.java.simpleName}")
            }
        }
        if (unreadable > 0) Log.w(TAG, "skipped $unreadable visit reminders this build cannot read")
        return written
    }

    private companion object {
        const val TAG = "DeviceSync"
    }
}

/** One key per edit: the same reminder at the same edit is the same item on both phones, and a newer edit is a new item. */
internal fun visitReminderKey(reminder: VisitReminder): String =
    fingerprintOf(listOf("visit-reminder", reminder.visitId, reminder.updatedAt.toEpochMilli()))

/** What travels: the visit, the lead, the day, the repeat and the edit time. Not whether this phone showed it. */
internal fun encodeVisitReminder(reminder: VisitReminder): ByteArray = buildJsonObject {
    put("visitId", reminder.visitId)
    reminder.lead?.takeIf { reminder.hasReminder }?.let { lead ->
        put("leadCount", lead.count)
        put("leadUnit", lead.unit.code)
        put("remindOn", reminder.remindOn.toString())
    }
    reminder.repeatMonths?.let { put("repeatMonths", it) }
    put("updatedAt", reminder.updatedAt.toEpochMilli())
}.toString().toByteArray(Charsets.UTF_8)

/**
 * Null for a payload this build cannot read; the caller skips it. A lead in a unit a later build
 * added, or a repeat this build does not take, is unreadable rather than a removal: reading it as
 * one would delete the row on both phones. A build from before repeats reads a row that only
 * repeats as removed, at the same edit time, so it never sends that back over the newer row.
 */
internal fun decodeVisitReminder(payload: ByteArray): VisitReminder? {
    val json = runCatching { ReminderJson.parseToJsonElement(payload.toString(Charsets.UTF_8)).jsonObject }.getOrNull() ?: return null
    val visitId = json.string("visitId")?.takeIf { it.isNotBlank() } ?: return null
    val updatedAt = json.long("updatedAt")?.let(Instant::ofEpochMilli) ?: return null
    val repeat = if ("repeatMonths" in json) json.long("repeatMonths")?.toInt()?.takeIf(VisitRepeats::isValid) ?: return null else null
    if ("leadUnit" !in json) return VisitReminder(visitId, lead = null, remindOn = null, updatedAt = updatedAt, repeatMonths = repeat)
    val unit = ReminderLeadUnit.of(json.string("leadUnit")) ?: return null
    val lead = json.long("leadCount")?.let { VisitReminderLead(it.toInt(), unit) }?.takeIf { it.isValid } ?: return null
    val remindOn = json.string("remindOn")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    return VisitReminder(visitId, lead, remindOn, updatedAt, repeatMonths = repeat)
}

private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

private val ReminderJson = Json { ignoreUnknownKeys = true }
