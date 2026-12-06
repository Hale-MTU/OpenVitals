package tech.mmarca.openvitals.features.backup

import android.content.SharedPreferences
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore

/** The record type of a setting in a backup. Phone sync does not list it, so a sync never carries settings. */
object SettingsBackupTypes {
    const val SETTING = "AppSetting"
    val all: Set<String> = setOf(SETTING)
}

/**
 * One preference file whose settings go into a backup. [carries] is false for a key that is not
 * the user's choice but this phone's state: a notice already seen, a permission already asked
 * for, a migration already run.
 */
class SettingsBackupFile(
    val name: String,
    val preferences: SharedPreferences,
    val carries: (key: String) -> Boolean = { true },
)

/**
 * The app's settings as backup items, one per setting. A setting's key ends in a hash of its
 * value, so one this phone already holds with the same value counts as already here, and one
 * with another value is written: on a restore the backup's settings win.
 *
 * The repositories read some of these files once and keep the values, so a restored setting
 * shows after the app starts again.
 */
class SettingsBackupStore(private val files: List<SettingsBackupFile>) : SyncRecordStore {

    private class Setting(val file: String, val name: String, val kind: String, val value: Any) {
        val key: String get() = "setting|$file|$name|${sha("$kind|${canonical(value)}")}"
    }

    override fun readKeys(types: Set<String>): Flow<String> = flow {
        if (SettingsBackupTypes.SETTING in types) held().forEach { emit(it.key) }
    }

    override fun readItemChunks(types: Set<String>, chunkSize: Int): Flow<List<SyncItem>> = flow {
        if (SettingsBackupTypes.SETTING !in types) return@flow
        held()
            .map { SyncItem(key = it.key, recordType = SettingsBackupTypes.SETTING, payload = encode(it)) }
            .chunked(chunkSize.coerceAtLeast(1))
            .forEach { emit(it) }
    }

    override fun accepts(item: SyncItem): Boolean {
        val setting = decode(item) ?: return false
        return files.any { it.name == setting.file && it.carries(setting.name) }
    }

    override suspend fun writeItems(items: List<SyncItem>): Set<String> {
        val landed = mutableSetOf<String>()
        val byFile = items.mapNotNull { item -> decode(item)?.let { item.key to it } }.groupBy { it.second.file }
        for ((fileName, settings) in byFile) {
            val file = files.firstOrNull { it.name == fileName } ?: continue
            val editor = file.preferences.edit()
            val keys = mutableListOf<String>()
            for ((key, setting) in settings) {
                if (!file.carries(setting.name)) continue
                @Suppress("UNCHECKED_CAST")
                when (setting.kind) {
                    KindBoolean -> editor.putBoolean(setting.name, setting.value as Boolean)
                    KindInt -> editor.putInt(setting.name, setting.value as Int)
                    KindLong -> editor.putLong(setting.name, setting.value as Long)
                    KindFloat -> editor.putFloat(setting.name, setting.value as Float)
                    KindString -> editor.putString(setting.name, setting.value as String)
                    KindStringSet -> editor.putStringSet(setting.name, setting.value as Set<String>)
                    else -> continue
                }
                keys += key
            }
            // To disk before the restore reports them: the app is started again right after.
            if (editor.commit()) landed += keys
        }
        return landed
    }

    private fun held(): List<Setting> = buildList {
        for (file in files) {
            for ((name, value) in file.preferences.all.toSortedMap()) {
                if (value == null || !file.carries(name)) continue
                val kind = when (value) {
                    is Boolean -> KindBoolean
                    is Int -> KindInt
                    is Long -> KindLong
                    is Float -> KindFloat
                    is String -> KindString
                    is Set<*> -> KindStringSet
                    else -> continue
                }
                add(Setting(file.name, name, kind, if (value is Set<*>) value.filterIsInstance<String>().toSet() else value))
            }
        }
    }

    private fun encode(setting: Setting): ByteArray = buildJsonObject {
        put("file", setting.file)
        put("name", setting.name)
        put("kind", setting.kind)
        when (val value = setting.value) {
            is Boolean -> put("value", value)
            is Number -> put("value", value)
            is String -> put("value", value)
            is Set<*> -> putJsonArray("value") { value.filterIsInstance<String>().sorted().forEach { add(it) } }
        }
    }.toString().toByteArray(Charsets.UTF_8)

    private fun decode(item: SyncItem): Setting? {
        if (item.recordType != SettingsBackupTypes.SETTING) return null
        val json = runCatching { Json.parseToJsonElement(item.payload.toString(Charsets.UTF_8)).jsonObject }.getOrNull() ?: return null
        val file = (json["file"] as? JsonPrimitive)?.content ?: return null
        val name = (json["name"] as? JsonPrimitive)?.content ?: return null
        val kind = (json["kind"] as? JsonPrimitive)?.content ?: return null
        val raw = json["value"] ?: return null
        val primitive = raw as? JsonPrimitive
        val value: Any = when (kind) {
            KindBoolean -> primitive?.takeIf { !it.isString }?.booleanOrNull
            KindInt -> primitive?.intOrNull
            KindLong -> primitive?.longOrNull
            KindFloat -> primitive?.floatOrNull
            KindString -> primitive?.takeIf { it.isString }?.content
            KindStringSet -> (raw as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet()
            else -> null
        } ?: return null
        return Setting(file, name, kind, value)
    }

    private companion object {
        const val KindBoolean = "boolean"
        const val KindInt = "int"
        const val KindLong = "long"
        const val KindFloat = "float"
        const val KindString = "string"
        const val KindStringSet = "strings"

        fun canonical(value: Any): String =
            if (value is Set<*>) value.filterIsInstance<String>().sorted().joinToString("\u0000") else value.toString()

        fun sha(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                .take(16).joinToString("") { "%02x".format(it) }
    }
}
