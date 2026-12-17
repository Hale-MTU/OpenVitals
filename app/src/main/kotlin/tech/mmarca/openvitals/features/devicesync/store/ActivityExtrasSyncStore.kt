package tech.mmarca.openvitals.features.devicesync.store

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.health.connect.client.records.ExerciseSessionRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordDao
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordEntity
import tech.mmarca.openvitals.data.mirror.db.toRecord
import tech.mmarca.openvitals.data.repository.decodeActivityMarkersOrNull
import tech.mmarca.openvitals.data.repository.encodeActivityMarkers
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore
import java.security.MessageDigest

/** Wire type names of what the app keeps beside a workout. A phone that does not list them is never sent them. */
object ActivityExtrasSyncTypes {
    const val MARKERS = "ActivityMarkers"
    const val COMAPS = "CoMapsSamples"
    val all: List<String> = listOf(MARKERS, COMAPS)
}

/**
 * The markers set during a recording and the CoMaps guidance it followed, which the app keeps
 * beside the workout and Health Connect has no place for.
 *
 * Each phone files them under its own id for the workout, so they travel under the workout's
 * phone-to-phone fingerprint, the key both phones compute alike, and are filed on arrival under
 * the receiving phone's own copy of that workout, found by that key or by its start time. A
 * workout this phone already has markers for keeps them.
 */
class ActivityExtrasSyncStore(
    private val markers: SharedPreferences,
    private val markersPrefix: String,
    private val coMaps: SharedPreferences,
    private val coMapsPrefix: String,
    private val records: MirrorRecordDao,
) : SyncRecordStore {

    private class Extra(val type: String, val sessionKey: String, val startMillis: Long, val raw: String) {
        val key: String get() = "extras|$type|$sessionKey|${sha(raw)}"
    }

    override fun readKeys(types: Set<String>): Flow<String> = flow {
        localExtras(types).forEach { emit(it.key) }
    }

    override fun readItemChunks(types: Set<String>, chunkSize: Int): Flow<List<SyncItem>> = flow {
        localExtras(types)
            .map { extra ->
                SyncItem(
                    key = extra.key,
                    recordType = extra.type,
                    payload = buildJsonObject {
                        put("session", extra.sessionKey)
                        put("start", extra.startMillis)
                        put("value", extra.raw)
                    }.toString().toByteArray(Charsets.UTF_8),
                )
            }
            .chunked(chunkSize.coerceAtLeast(1))
            .forEach { emit(it) }
    }

    override suspend fun writeItems(items: List<SyncItem>): Set<String> {
        val landed = mutableSetOf<String>()
        for (item in items) {
            val json = runCatching { Json.parseToJsonElement(item.payload.toString(Charsets.UTF_8)).jsonObject }
                .getOrNull() ?: continue
            val sessionKey = (json["session"] as? JsonPrimitive)?.content ?: continue
            val start = (json["start"] as? JsonPrimitive)?.longOrNull ?: continue
            val raw = (json["value"] as? JsonPrimitive)?.content?.let { portableValue(item.recordType, it) } ?: continue
            val (preferences, prefix) = fileOf(item.recordType) ?: continue
            val session = localSession(sessionKey, start) ?: continue
            // Markers set on this phone stay; another phone's do not replace them. A copy can file them under its client id.
            val held = listOfNotNull(session.mirrorId, session.clientRecordId)
                .any { !preferences.getString(prefix + it, null).isNullOrEmpty() }
            if (!held) preferences.edit { putString(prefix + session.mirrorId, raw) }
            landed += item.key
        }
        return landed
    }

    private suspend fun localExtras(types: Set<String>): List<Extra> = buildList {
        for (type in types) {
            val (preferences, prefix) = fileOf(type) ?: continue
            for ((key, value) in preferences.all) {
                if (!key.startsWith(prefix)) continue
                val raw = (value as? String)?.let { portableValue(type, it) }?.takeIf { it.isNotEmpty() } ?: continue
                val id = key.removePrefix(prefix)
                val row = records.byAnyId(id)
                    ?: records.byClientRecordIds(MirrorRecordType.ExerciseSession.code, listOf(id)).singleOrNull()
                    ?: continue
                val session = runCatching { row.toRecord() as? ExerciseSessionRecord }.getOrNull() ?: continue
                add(Extra(type, syncFingerprint(session), row.startMillis, raw))
            }
        }
    }

    /** This phone's copy of the workout with [sessionKey]: received under that key, or its own at that start. */
    private suspend fun localSession(sessionKey: String, startMillis: Long): MirrorRecordEntity? {
        val type = MirrorRecordType.ExerciseSession.code
        records.byClientRecordIds(type, listOf(sessionKey)).firstOrNull()?.let { return it }
        return records.pageAscending(type, startMillis, startMillis + 1, Long.MIN_VALUE, 0, MaxSameStart)
            .firstOrNull { row ->
                runCatching { (row.toRecord() as? ExerciseSessionRecord)?.let(::syncFingerprint) == sessionKey }
                    .getOrDefault(false)
            }
    }

    /** A marker's photo stays on the phone that took it: the other phone has no file behind the id. */
    private fun portableValue(type: String, raw: String): String? {
        if (type != ActivityExtrasSyncTypes.MARKERS) return raw
        return raw.decodeActivityMarkersOrNull()?.map { it.copy(photoId = null) }?.encodeActivityMarkers()
    }

    private fun fileOf(type: String): Pair<SharedPreferences, String>? = when (type) {
        ActivityExtrasSyncTypes.MARKERS -> markers to markersPrefix
        ActivityExtrasSyncTypes.COMAPS -> coMaps to coMapsPrefix
        else -> null
    }

    private companion object {
        const val MaxSameStart = 50

        fun sha(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                .take(16).joinToString("") { "%02x".format(it) }
    }
}
