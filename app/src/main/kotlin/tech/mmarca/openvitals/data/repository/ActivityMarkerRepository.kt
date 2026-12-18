package tech.mmarca.openvitals.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordDao
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarkerType

@Singleton
class ActivityMarkerRepository @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences(PreferencesName, Context.MODE_PRIVATE)

    fun markersForActivity(activityId: String): List<ActivityRecordingMarker> =
        preferences.getString(activityId.key(), null)
            .orEmpty()
            .decodeMarkers()
            .sortedBy { it.time }

    fun setMarkersForActivity(activityId: String, markers: List<ActivityRecordingMarker>, oldIds: List<String> = emptyList()) {
        preferences.edit {
            for (oldId in oldIds) if (oldId != activityId) remove(oldId.key())
            if (activityId.isBlank() || markers.isEmpty()) {
                remove(activityId.key())
            } else {
                putString(activityId.key(), markers.encodeMarkers())
            }
        }
    }

    fun deleteMarkersForActivity(activityId: String) {
        if (activityId.isBlank()) return
        preferences.edit {
            remove(activityId.key())
        }
    }

    private fun String.key(): String = KeyPrefix + this

    private fun List<ActivityRecordingMarker>.encodeMarkers(): String =
        joinToString(separator = "\n") { marker ->
            listOf(
                marker.id,
                marker.time.toEpochMilli().toString(),
                marker.latitude.toString(),
                marker.longitude.toString(),
                marker.altitudeMeters?.toString().orEmpty(),
                marker.name.encodeCompactText(),
                marker.note.encodeCompactText(),
                marker.type.encodeCompactText(),
            ).joinToString(separator = ",")
        }

    private fun String.decodeMarkers(): List<ActivityRecordingMarker> =
        lineSequence()
            .mapNotNull { line ->
                val parts = line.split(',')
                if (parts.size < 8) return@mapNotNull null
                ActivityRecordingMarker(
                    id = parts[0].takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                    time = parts[1].toLongOrNull()?.let(Instant::ofEpochMilli) ?: return@mapNotNull null,
                    latitude = parts[2].toDoubleOrNull() ?: return@mapNotNull null,
                    longitude = parts[3].toDoubleOrNull() ?: return@mapNotNull null,
                    altitudeMeters = parts[4].toDoubleOrNull(),
                    name = parts[5].decodeCompactText().ifBlank { "Marker" },
                    note = parts[6].decodeCompactText(),
                    type = parts[7].decodeCompactText().ifBlank { ActivityRecordingMarkerType.Generic.value },
                )
            }
            .toList()

    private fun String.encodeCompactText(): String =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(toByteArray(StandardCharsets.UTF_8))

    private fun String.decodeCompactText(): String =
        runCatching {
            String(Base64.getUrlDecoder().decode(this), StandardCharsets.UTF_8)
        }.getOrDefault("")

    internal companion object {
        const val PreferencesName = "activity_marker_metadata"

        /** Before the activity's id in a preference key. Phone-to-phone sync reads the file by these. */
        const val KeyPrefix = "activity_markers_"
    }
}

/** A rebuild discards local aliases. Move any extras that still use them first. */
internal suspend fun Context.preserveWorkoutExtras(records: MirrorRecordDao) {
    suspend fun move(name: String, prefix: String) {
        val prefs = getSharedPreferences(name, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for ((key, value) in prefs.all) {
            if (!key.startsWith(prefix) || value !is String) continue
            val id = key.removePrefix(prefix)
            val row = records.keyByAnyId(id) ?: continue
            if (row.type != MirrorRecordType.ExerciseSession.code || row.localId != id) continue
            val target = prefix + (row.hcId ?: continue)
            if (!prefs.contains(target)) editor.putString(target, value)
            editor.remove(key)
        }
        check(editor.commit()) { "Could not move workout extras." }
    }
    move(ActivityMarkerRepository.PreferencesName, ActivityMarkerRepository.KeyPrefix)
    move(CoMapsNavigationRepositoryImpl.PreferencesName, CoMapsNavigationRepositoryImpl.KeyPrefix)
}
