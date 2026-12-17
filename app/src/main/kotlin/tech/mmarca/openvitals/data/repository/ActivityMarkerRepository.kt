package tech.mmarca.openvitals.data.repository

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.features.manualentry.activity.recording.KeyMarkers
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecordingPreferencesName

@Singleton
class ActivityMarkerRepository @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val preferences = context.getSharedPreferences(PreferencesName, Context.MODE_PRIVATE)
    private val recording = context.getSharedPreferences(RecordingPreferencesName, Context.MODE_PRIVATE)
    private val photos = ActivityMarkerPhotoFiles(context)
    private val lock = Any()
    private val pendingWrites = mutableSetOf<String>()
    private val pendingPhotoDeletes = mutableSetOf<String>()
    private var recoveryRequested = false
    private var recovered = false

    fun markersForActivity(activityId: String, clientRecordId: String? = null): List<ActivityRecordingMarker> =
        readMarkers(activityId.key()).ifEmpty { clientRecordId?.key()?.let(::readMarkers).orEmpty() }.sortedBy { it.time }

    suspend fun setMarkersForActivity(
        activityId: String,
        markers: List<ActivityRecordingMarker>,
        clientRecordId: String? = null,
    ): Unit = withContext(Dispatchers.IO) {
        if (activityId.isBlank()) return@withContext
        synchronized(lock) {
            val key = markerKey(activityId, clientRecordId)
            val previous = preferences.getString(key, null).orEmpty()
            val next = markers.encodeActivityMarkers()
            if (previous != next || key in pendingWrites) {
                pendingPhotoDeletes += previous.decodeActivityMarkers().photoIds() - markers.photoIds()
                commitMarkers(key, next)
            }
        }
    }

    /** The same bulk-import client ID must not replace subsequent user edits. */
    internal suspend fun storeImportedMarkers(activityId: String, markers: List<ActivityRecordingMarker>): Unit =
        withContext(Dispatchers.IO) {
            if (markers.isEmpty() || activityId.isBlank()) return@withContext
            synchronized(lock) {
                val key = activityId.key()
                if (!preferences.contains(key) || key in pendingWrites) {
                    commitMarkers(key, markers.encodeActivityMarkers())
                } else {
                    deleteUnlinked(markers.photoIds())
                }
            }
        }

    suspend fun deleteMarkersForActivity(activityId: String, clientRecordId: String? = null): Unit =
        withContext(Dispatchers.IO) {
            val keys = listOfNotNull(activityId, clientRecordId).filter(String::isNotBlank).map { it.key() }.distinct()
            synchronized(lock) {
                val previous = keys.flatMap { preferences.getString(it, null).orEmpty().decodeActivityMarkers() }
                if (keys.any { preferences.contains(it) || it in pendingWrites }) {
                    pendingPhotoDeletes += previous.photoIds()
                    commitMarkerChanges(keys) { keys.forEach { remove(it) } }
                }
            }
        }

    /** The bounded retained copy. Never pass a URI or a filesystem path. */
    suspend fun readPhoto(photoId: String): ByteArray? = withContext(Dispatchers.IO) { photos.read(photoId) }

    suspend fun retainPhoto(open: () -> InputStream): String = withContext(Dispatchers.IO) {
        synchronized(lock) { open().use { photos.retain(it) } }
    }

    internal suspend fun discardUnlinkedPhoto(photoId: String, flushRecorder: Boolean = false): Unit =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                // Wait for the recorder's pending apply before removing a file its old disk state may still reference.
                if (!flushRecorder || recording.edit().commit()) deleteUnlinked(setOf(photoId))
            }
        }

    /** Keep both live and finished recorder references across process death. Drafts may be in flight. */
    internal suspend fun recoverPhotoFiles() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            recoveryRequested = true
            recoverPhotoFilesLocked()
        }
    }

    private fun recoverPhotoFilesLocked() {
        if (recovered || pendingWrites.isNotEmpty()) return
        recovered = true
        val cutoff = System.currentTimeMillis() - OrphanGraceMillis
        val oldFiles = photos.retainedDirectory.listFiles().orEmpty().filter { it.lastModified() < cutoff }
        val referenced = if (oldFiles.isEmpty()) emptySet() else referencedPhotoIds()
        oldFiles.filter { it.extension != "jpg" || it.photoId() !in referenced }.forEach { it.delete() }
        photos.captureDirectory.listFiles().orEmpty().filter { it.lastModified() < cutoff }.forEach { it.delete() }
    }

    private fun commitMarkers(key: String, encoded: String) = commitMarkerChanges(listOf(key)) {
        if (encoded.isEmpty()) remove(key) else putString(key, encoded)
    }

    private fun commitMarkerChanges(keys: List<String>, write: SharedPreferences.Editor.() -> Unit) {
        try {
            preferences.editForRestore(write = write)
        } catch (failure: AmbiguousRestorePreferenceCommit) {
            pendingWrites.addAll(keys)
            throw failure
        }
        pendingWrites.removeAll(keys.toSet())
        deleteUnlinked(emptySet())
        if (recoveryRequested) recoverPhotoFilesLocked()
    }

    private fun markerKey(activityId: String, clientRecordId: String?): String =
        listOfNotNull(activityId, clientRecordId).map { it.key() }
            .firstOrNull { preferences.contains(it) || it in pendingWrites } ?: activityId.key()

    private fun readMarkers(key: String): List<ActivityRecordingMarker> =
        preferences.getString(key, null).orEmpty().decodeActivityMarkers()

    private fun deleteUnlinked(photoIds: Set<String>) {
        // A failed commit may still have a photo reference on disk.
        pendingPhotoDeletes += photoIds
        if (pendingPhotoDeletes.isEmpty() || pendingWrites.isNotEmpty()) return
        (pendingPhotoDeletes - referencedPhotoIds()).forEach { photos.retainedFile(it)?.delete() }
        pendingPhotoDeletes.clear()
    }

    private fun referencedPhotoIds(): Set<String> = buildSet {
        preferences.all.forEach { (key, value) ->
            if (key.startsWith(KeyPrefix) && value is String) addAll(value.decodeActivityMarkers().photoIds())
        }
        addAll(recording.getString(KeyMarkers, null).orEmpty().decodeActivityMarkers().photoIds())
    }

    private fun String.key(): String = "$KeyPrefix$this"
    private fun File.photoId(): String = name.substringBefore('.')
    private fun List<ActivityRecordingMarker>.photoIds(): Set<String> = mapNotNullTo(mutableSetOf()) { it.photoId }

    internal companion object {
        const val PreferencesName = "activity_marker_metadata"
        const val KeyPrefix = "activity_markers_"
        const val OrphanGraceMillis = 24 * 60 * 60 * 1000L
    }
}
