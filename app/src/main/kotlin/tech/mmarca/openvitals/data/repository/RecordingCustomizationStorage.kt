package tech.mmarca.openvitals.data.repository

import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.Base64
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardField
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardItemSize
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardLayout
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardTemplate
import tech.mmarca.openvitals.domain.preferences.NamedRecordingLayout
import tech.mmarca.openvitals.domain.preferences.RecordingSamplingOverrides
import tech.mmarca.openvitals.domain.preferences.RecordingSportColor
import tech.mmarca.openvitals.domain.preferences.RecordingSportIcon
import tech.mmarca.openvitals.domain.preferences.RecordingSportSnapshot
import tech.mmarca.openvitals.domain.preferences.isRecorderId

internal const val RecordingSportPrefix = "recording_sport_"
internal const val RecordingSamplingPrefix = "recording_sampling_"
internal const val NamedRecordingLayoutPrefix = "recording_named_layout_"

internal fun SharedPreferences.recorderRows(prefix: String): Map<String, String> = all.mapNotNull { (key, value) ->
    (value as? String)?.takeIf { key.startsWith(prefix) }?.let { key.removePrefix(prefix) to it }
}.toMap()

internal fun SharedPreferences.saveRecorderRow(prefix: String, id: String, value: String?) = edit {
    if (value == null) remove(prefix + id) else putString(prefix + id, value)
}

private fun String.encodeName() = Base64.getUrlEncoder().withoutPadding().encodeToString(encodeToByteArray())
private fun String.decodeName() = Base64.getUrlDecoder().decode(this).decodeToString(throwOnInvalidSequence = true)

internal fun RecordingSportSnapshot.encodeSport() = listOf(
    title.encodeName(), baseTypeId, icon.name, color.name, met?.toString() ?: "", if (gpsForOther) "1" else "0",
).joinToString(":")

internal fun decodeRecordingSport(id: String, raw: String): RecordingSportSnapshot? = runCatching {
    val parts = raw.split(':').also { require(it.size == 6 && raw.length <= 512) }
    RecordingSportSnapshot(
        id, parts[0].decodeName(), parts[1], enumValueOf(parts[2]), enumValueOf(parts[3]),
        parts[4].takeIf(String::isNotEmpty)?.toDouble(), parts[5] == "1",
    ).also { require(it.encodeSport() == raw) }
}.getOrNull()

internal fun RecordingSamplingOverrides.encodeSampling() =
    listOf(minDistanceMeters, timeMillis, accuracyMeters, gapMeters, if (smoothSpeed) 1 else 0)
        .joinToString(":") { it?.toString().orEmpty() }

internal fun decodeRecordingSampling(raw: String): RecordingSamplingOverrides? = runCatching {
    val parts = raw.split(':').also { require(it.size == 5 && raw.length <= 32) }
        .map { it.takeIf(String::isNotEmpty)?.toInt() }
    RecordingSamplingOverrides(parts[0], parts[1], parts[2], parts[3], parts[4] == 1)
        .also { require(it.encodeSampling() == raw) }
}.getOrNull()

internal fun NamedRecordingLayout.encodeNamedLayout() = "${name.encodeName()}:${layout.encodeRecorderLayout()}"

internal fun decodeNamedRecordingLayout(id: String, raw: String): NamedRecordingLayout? = runCatching {
    require(isRecorderId(id) && raw.length <= 1024)
    val (name, layout) = raw.split(':', limit = 2)
    NamedRecordingLayout(id, name.decodeName(), requireNotNull(decodeRecorderLayout(layout)))
        .also { require(it.encodeNamedLayout() == raw) }
}.getOrNull()

internal fun ActivityRecordingDashboardLayout.encodeRecorderLayout(): String = normalized().let { layout ->
    val grid = layout.selectedColumns?.let { "columns-$it" } ?: layout.template.name
    grid + "|" + layout.items.joinToString(",") { "${it.field.name}=${it.size.toPreferenceString()}" }
}

internal fun decodeRecorderLayout(raw: String): ActivityRecordingDashboardLayout? {
    if (raw.length > 1024) return null
    val parts = raw.split('|', limit = 2)
    if (parts.size != 2) return null
    val columns = parts[0].removePrefix("columns-").toIntOrNull()?.takeIf { it in 2..4 }
    if (columns == null && ActivityRecordingDashboardTemplate.entries.none { it.name == parts[0] }) return null
    val fields = linkedMapOf<ActivityRecordingDashboardField, ActivityRecordingDashboardItemSize?>()
    for (item in parts[1].split(',')) {
        val tokens = item.split('=', limit = 2)
        val field = ActivityRecordingDashboardField.entries.firstOrNull { it.name == tokens[0] } ?: continue
        fields[field] = tokens.getOrNull(1)?.let(ActivityRecordingDashboardItemSize::fromPreferenceString)
    }
    return ActivityRecordingDashboardLayout(
        fields = fields.keys.toList(), sizes = fields.mapNotNull { (field, size) -> size?.let { field to it } }.toMap(),
        selectedColumns = columns,
    ).normalized()
}
