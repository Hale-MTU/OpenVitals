package tech.mmarca.openvitals.data.repository

import java.time.Instant
import java.util.Base64
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarkerType

// The live recorder and saved workouts use the same legacy eight columns. A photo is optional.
internal fun List<ActivityRecordingMarker>.encodeActivityMarkers(): String = joinToString("\n") { marker ->
    listOf(
        marker.id,
        marker.time.toEpochMilli().toString(),
        marker.latitude.toString(),
        marker.longitude.toString(),
        marker.altitudeMeters?.toString().orEmpty(),
        marker.name.ifBlank { DefaultMarkerName }.encodeMarkerText(),
        marker.note.encodeMarkerText(),
        marker.type.encodeMarkerText(),
        marker.photoId?.takeIf(String::isMarkerPhotoId).orEmpty(),
    ).joinToString(",")
}

internal fun String.decodeActivityMarkers(): List<ActivityRecordingMarker> = lineSequence().mapNotNull { line ->
    val parts = line.split(',')
    if (parts.size < 8) return@mapNotNull null
    ActivityRecordingMarker(
        id = parts[0].takeIf(String::isNotBlank) ?: return@mapNotNull null,
        time = parts[1].toLongOrNull()?.let(Instant::ofEpochMilli) ?: return@mapNotNull null,
        latitude = parts[2].toDoubleOrNull() ?: return@mapNotNull null,
        longitude = parts[3].toDoubleOrNull() ?: return@mapNotNull null,
        altitudeMeters = parts[4].toDoubleOrNull(),
        name = parts[5].decodeMarkerText().ifBlank { DefaultMarkerName },
        note = parts[6].decodeMarkerText(),
        type = parts[7].decodeMarkerText().ifBlank { ActivityRecordingMarkerType.Generic.value },
        photoId = parts.getOrNull(8)?.takeIf(String::isMarkerPhotoId),
    )
}.toList()

/** Null for a malformed row: a marker set is passed on whole or not at all. */
internal fun String.decodeActivityMarkersOrNull(): List<ActivityRecordingMarker>? {
    val rows = lineSequence().map { it.split(',') }.toList()
    if (rows.any { parts ->
            parts.size !in 8..9 || (parts[4].isNotEmpty() && parts[4].toDoubleOrNull()?.isFinite() != true) ||
                parts.subList(5, 8).any { runCatching { Base64.getUrlDecoder().decode(it) }.isFailure } ||
                parts.getOrNull(8)?.let { it.isNotEmpty() && !it.isMarkerPhotoId() } == true
        }
    ) return null
    val markers = decodeActivityMarkers()
    return markers.takeIf {
        it.size == rows.size && it.map { marker -> marker.id }.toSet().size == it.size &&
            it.all { marker -> marker.latitude in -90.0..90.0 && marker.longitude in -180.0..180.0 }
    }?.sortedBy { it.time }
}

internal fun String.encodeMarkerText(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(toByteArray(Charsets.UTF_8))

internal fun String.decodeMarkerText(): String =
    runCatching { String(Base64.getUrlDecoder().decode(this), Charsets.UTF_8) }.getOrDefault("")

internal fun String.isMarkerPhotoId(): Boolean = MarkerPhotoIdPattern.matches(this)

private const val DefaultMarkerName = "Marker"
private val MarkerPhotoIdPattern = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
