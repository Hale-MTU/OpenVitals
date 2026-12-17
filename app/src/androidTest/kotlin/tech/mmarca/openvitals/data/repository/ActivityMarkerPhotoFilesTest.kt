package tech.mmarca.openvitals.data.repository

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.features.activity.writeActivityRouteKmz
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryMarkerPhotoChanges
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryUiState
import tech.mmarca.openvitals.features.manualentry.activity.createMarkerPhotoCapture
import tech.mmarca.openvitals.features.manualentry.activity.deleteMarkerPhotoCapture
import tech.mmarca.openvitals.features.manualentry.activity.recording.KeyMarkers
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecordingPreferencesName
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.RouteFileParser
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.withLocalMarkerPhotos

@RunWith(AndroidJUnit4::class)
class ActivityMarkerPhotoFilesTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val sandbox = File(app.cacheDir, "marker-photo-test-${UUID.randomUUID()}").apply { mkdirs() }
    private val prefs = mutableSetOf<String>()
    private var failNextMarkerCommit = false
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = sandbox
        override fun getCacheDir() = sandbox
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val testName = "${sandbox.name}-$name"
            prefs += testName
            val store = app.getSharedPreferences(testName, mode)
            if (name != "activity_marker_metadata") return store
            return object : SharedPreferences by store {
                override fun edit(): SharedPreferences.Editor {
                    val editor = store.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun commit(): Boolean {
                            val result = editor.commit()
                            if (!failNextMarkerCommit) return result
                            failNextMarkerCommit = false
                            return false
                        }
                    }
                }
            }
        }
    }
    private val files = ActivityMarkerPhotoFiles(context)

    @After fun removeSyntheticFiles() {
        sandbox.deleteRecursively()
        prefs.forEach { app.deleteSharedPreferences(it) }
    }

    @Test fun retainsOnlyBoundedPixelsWithoutSourceExif() {
        val source = File(sandbox, "source.jpg")
        source.writeBytes(syntheticJpeg(width = 2100, height = 1400))
        ExifInterface(source.absolutePath).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "13/1,0/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "42/1,0/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            setAttribute(ExifInterface.TAG_USER_COMMENT, "SYNTHETIC-PRIVATE-MARKER")
            saveAttributes()
        }
        assertNotNull(ExifInterface(source.absolutePath).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        val id = source.inputStream().use { files.retain(it) }
        source.delete()

        val retained = requireNotNull(files.read(id))
        assertTrue(retained.size <= MaxMarkerPhotoBytes)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(retained, 0, retained.size, options)
        assertEquals(1600, options.outWidth)
        assertTrue(options.outHeight in 1..1600)
        val exif = ExifInterface(retained.inputStream())
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE))
        assertNull(exif.getAttribute(ExifInterface.TAG_USER_COMMENT))
        assertNotNull(files.preview(id)?.also { it.recycle() })
        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", requireNotNull(files.retainedFile(id)))
        }
    }

    @Test fun rejectsOversizedAndNonImageInputWithoutCreatingAFile() {
        val large = object : InputStream() {
            private var remaining = 16 * 1024 * 1024 + 1
            override fun read(): Int = if (remaining-- > 0) 0 else -1
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                if (remaining == 0) return -1
                val count = minOf(remaining, length)
                bytes.fill(0, offset, offset + count)
                remaining -= count
                return count
            }
        }
        val error = assertThrows(IllegalArgumentException::class.java) { files.retain(large) }
        assertTrue(error.message.orEmpty().contains("too large"))
        assertThrows(Exception::class.java) { files.retain("not an image".byteInputStream()) }
        assertTrue(files.retainedDirectory.listFiles().isNullOrEmpty())
    }

    @Test fun cancelledCameraResultDoesNotReadOrKeepTheRawCapture() = runBlocking {
        val id = UUID.randomUUID().toString()
        app.createMarkerPhotoCapture(id)
        val capture = requireNotNull(ActivityMarkerPhotoFiles(app).captureFile(id))
        capture.writeBytes(syntheticJpeg())
        var opened = false
        coroutineScope {
            val photos = ActivityEntryMarkerPhotoChanges(this, null, null, MutableStateFlow(ActivityEntryUiState()), null)
            photos.submit(null, live = false, openImage = { opened = true; capture.inputStream() }) {
                app.deleteMarkerPhotoCapture(id)
            }
        }
        assertFalse(opened)
        assertFalse(capture.exists())
    }

    @Test fun recoveryKeepsRecorderAndSavedReferencesAndDeletionRespectsSharedCopies() = runBlocking {
        val repository = ActivityMarkerRepository(context)
        val recorderPhoto = repository.retainPhoto { syntheticJpeg().inputStream() }
        val savedPhoto = repository.retainPhoto { syntheticJpeg().inputStream() }
        val orphan = repository.retainPhoto { syntheticJpeg().inputStream() }
        val recorderMarker = marker(recorderPhoto)
        val savedMarker = marker(savedPhoto)
        repository.setMarkersForActivity("client-workout", listOf(savedMarker))
        context.getSharedPreferences(RecordingPreferencesName, Context.MODE_PRIVATE).edit()
            .putString(KeyMarkers, listOf(recorderMarker).encodeActivityMarkers()).commit()
        listOf(recorderPhoto, savedPhoto, orphan).forEach {
            requireNotNull(files.retainedFile(it)).setLastModified(System.currentTimeMillis() - 2 * 86_400_000L)
        }

        val rebooted = ActivityMarkerRepository(context)
        rebooted.recoverPhotoFiles()
        assertNull(rebooted.readPhoto(orphan))
        assertNotNull(rebooted.readPhoto(recorderPhoto))
        assertEquals(listOf(savedMarker), rebooted.markersForActivity("health-connect-id", "client-workout"))
        rebooted.deleteMarkersForActivity("health-connect-id", "client-workout")
        assertNull(rebooted.readPhoto(savedPhoto))
    }

    @Test fun failedMarkerRemovalDefersRecoveryUntilTheRemovalIsRetried() = runBlocking {
        val repository = ActivityMarkerRepository(context)
        val photo = repository.retainPhoto { syntheticJpeg().inputStream() }
        val unrelatedOrphan = repository.retainPhoto { syntheticJpeg().inputStream() }
        repository.setMarkersForActivity("client-workout", listOf(marker(photo)))
        listOf(photo, unrelatedOrphan).forEach {
            check(requireNotNull(files.retainedFile(it)).setLastModified(System.currentTimeMillis() - 2 * 86_400_000L))
        }
        failNextMarkerCommit = true

        val removal = runCatching { repository.deleteMarkersForActivity("workout", "client-workout") }
        assertTrue(removal.isFailure)
        assertTrue(repository.markersForActivity("workout", "client-workout").isEmpty())
        repository.recoverPhotoFiles()
        assertNotNull(repository.readPhoto(photo))
        assertNotNull(repository.readPhoto(unrelatedOrphan))

        repository.deleteMarkersForActivity("workout", "client-workout")
        assertNull(repository.readPhoto(photo))
        assertNull(repository.readPhoto(unrelatedOrphan))
    }

    @Test fun kmzReimportReencodesImageAndRebindsTheMarkerToNewLocalBytes() = runBlocking {
        val repository = ActivityMarkerRepository(context)
        val sourceId = repository.retainPhoto { syntheticJpeg().inputStream() }
        val original = marker(sourceId)
        val points = listOf(point(original.time), point(original.time.plusSeconds(60)).copy(latitude = 0.101))
        val workout = ExerciseData(
            id = "synthetic", title = null, exerciseType = 56, startTime = points.first().time, endTime = points.last().time,
            durationMs = 60_000, source = "test",
        )
        val archive = ByteArrayOutputStream()
        writeActivityRouteKmz(workout, points, archive, listOf(original), readPhoto = files::read)
        val imported = RouteFileParser.parseFile(archive.toByteArray()).withLocalMarkerPhotos(repository)
        val importedMarker = imported.markers.single()
        val localId = requireNotNull(importedMarker.photoId)
        assertNotEquals(sourceId, localId)
        assertEquals(original.copy(photoId = localId), importedMarker)
        assertTrue(imported.kmzPhotoEntries.isEmpty())
        repository.discardUnlinkedPhoto(sourceId)
        assertNotNull(files.preview(localId)?.also { it.recycle() })
    }

    private fun marker(photoId: String) = ActivityRecordingMarker(
        id = "synthetic-marker", time = Instant.parse("2026-01-01T01:00:00Z"),
        latitude = 0.1, longitude = 0.2, altitudeMeters = null, name = "Test marker", note = "Synthetic", photoId = photoId,
    )

    private fun point(time: Instant) = ExerciseRoutePoint(
        time = time, latitude = 0.1, longitude = 0.2, altitudeMeters = null,
        horizontalAccuracyMeters = null, verticalAccuracyMeters = null,
    )

    private fun syntheticJpeg(width: Int = 32, height: Int = 24): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.MAGENTA)
        return ByteArrayOutputStream().also {
            try { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) } finally { bitmap.recycle() }
        }.toByteArray()
    }
}
