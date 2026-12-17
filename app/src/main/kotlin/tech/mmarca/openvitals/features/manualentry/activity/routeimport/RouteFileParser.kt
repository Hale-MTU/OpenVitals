package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.data.repository.ActivityMarkerRepository
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.features.activity.copyWorkoutZipTo
import tech.mmarca.openvitals.features.activity.isLocalWorkoutDocument
import tech.mmarca.openvitals.features.activity.stageWorkoutGpxEntries

data class RouteFileImport(
    val fileName: String?,
    val points: List<ExerciseRoutePoint>,
    val distanceMeters: Double,
    val elevationGainedMeters: Double,
    val activeCaloriesKcal: Double? = null,
    val totalCaloriesKcal: Double? = null,
    val startTime: Instant,
    val endTime: Instant,
    val durationSeconds: Long? = null,
    val name: String? = null,
    val description: String? = null,
    val type: String? = null,
    /** The per-second series the file recorded. Named for the BLE recorder: same series, same write path. */
    val bleSamples: BleRecordingSampleBuffer = BleRecordingSampleBuffer(),
    val hasRecordedTimestamps: Boolean = true,
    val hasImportedTimeRange: Boolean = true,
    /** A hash of the file's bytes. The same file always gives the same key, whatever its name. */
    val contentKey: String? = null,
    val markers: List<ActivityRecordingMarker> = emptyList(),
    internal val kmzPhotoEntries: Map<String, ByteArray> = emptyMap(),
    val routeGaps: List<RouteGap> = emptyList(),
    val pauseIntervals: List<ActivityPauseInterval> = emptyList(),
)

@Singleton
class RouteFileImporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val elevationCorrector: RouteElevationCorrector,
    private val markerRepository: ActivityMarkerRepository? = null,
) {
    suspend fun import(uri: Uri): RouteFileImport = withContext(Dispatchers.IO) {
        val fileName = uri.displayName(context)
        val routeBytes = context.contentResolver.openInputStream(uri)
            ?.use { it.readBytesBounded(MaxRouteFileBytes, "Activity file is too large.") }
            ?: throw IllegalArgumentException("Unable to read activity file.")

        val route = elevationCorrector.correct(RouteFileParser.parseFile(routeBytes, fileName = fileName))
        route.withLocalMarkerPhotos(markerRepository)
    }

    internal suspend fun withGpxArchive(uri: Uri, consume: suspend (List<Pair<String, File>>) -> Unit) {
        require(uri.isLocalWorkoutDocument())
        val directory = withContext(Dispatchers.IO) { createTempDirectory(context.cacheDir.toPath(), "workout-import-").toFile() }
        try {
            val entries = withContext(Dispatchers.IO) {
                val archive = File(directory, "workouts.zip")
                context.contentResolver.openInputStream(uri)?.use { it.copyWorkoutZipTo(archive) } ?: throw IOException()
                archive.stageWorkoutGpxEntries(directory).also { archive.delete() }
            }
            consume(entries)
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { directory.deleteRecursively() }
        }
    }

    internal suspend fun importGpxDocument(uri: Uri): RouteFileImport = withContext(Dispatchers.IO) {
        require(uri.isLocalWorkoutDocument())
        val bytes = context.contentResolver.openInputStream(uri)
            ?.use { it.readBytesBounded(MaxRouteFileBytes, "Activity file is too large.") } ?: throw IOException()
        elevationCorrector.correct(RouteFileParser.parseGpxFile(bytes, uri.displayName(context)))
    }

    internal suspend fun importGpxEntry(name: String, file: File): RouteFileImport = withContext(Dispatchers.IO) {
        elevationCorrector.correct(RouteFileParser.parseGpxFile(file.readBytes(), name))
    }

    /**
     * The nightly HRV readings a wellness FIT carries: the fallback for a non-activity FIT. It runs
     * after [import] failed, outside that failure's handling, so it never throws: a file too large,
     * moved or unreadable holds no readings, and the caller reports the first failure.
     */
    internal suspend fun importFitWellnessHrv(uri: Uri): List<FitHrvReading> = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(uri)
                ?.use { it.readBytesBounded(MaxRouteFileBytes, "Activity file is too large.") }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return@withContext emptyList()
        if (!bytes.isFitFile()) return@withContext emptyList()
        runCatching { FitRouteParser.parseWellnessHrv(bytes) }.getOrDefault(emptyList())
    }
}

internal suspend fun RouteFileImport.withLocalMarkerPhotos(repository: ActivityMarkerRepository?): RouteFileImport {
    val ids = markers.mapNotNull { it.photoId }.distinct()
    if (ids.isEmpty()) return this
    repository?.recoverPhotoFiles()
    val localIds = ids.associateWith { id ->
        val bytes = kmzPhotoEntries[id]
        // Never bind a supplied identifier to an existing private photo on this device.
        val retained = if (bytes == null || repository == null) null else {
            runCatchingCancellable { repository.retainPhoto { bytes.inputStream() } }.getOrNull()
        }
        retained ?: UUID.randomUUID().toString()
    }
    return copy(
        markers = markers.map { it.copy(photoId = it.photoId?.let(localIds::get)) },
        kmzPhotoEntries = emptyMap(),
    )
}


internal object RouteFileParser {
    /** 96 bits of the digest: far past any collision among one person's files, and short in a client id. */
    private const val ContentKeyBytes = 12

    fun parseFile(fileBytes: ByteArray, fileName: String? = null): RouteFileImport =
        parseFileContent(fileBytes, fileName).copy(contentKey = fileBytes.contentKey())

    fun parseGpxFile(bytes: ByteArray, fileName: String?): RouteFileImport {
        val xml = bytes.toString(Charsets.UTF_8)
        require(!xml.contains("<!DOCTYPE", ignoreCase = true))
        return GpxRouteParser.parse(xml, fileName, requireGpxRoot = true).copy(contentKey = bytes.contentKey())
    }

    private fun ByteArray.contentKey(): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(this)
            .take(ContentKeyBytes)
            .joinToString("") { "%02x".format(it) }

    private fun parseFileContent(fileBytes: ByteArray, fileName: String?): RouteFileImport {
        require(fileBytes.size <= MaxRouteFileBytes) {
            "Activity file is too large."
        }
        try {
            if (fileBytes.isFitFile() || fileName.hasExtension("fit")) {
                return FitRouteParser.parse(fileBytes, fileName = fileName)
            }

            if (fileBytes.isZipArchive() || fileName.hasExtension("kmz")) {
                return KmzRouteParser.parse(fileBytes, fileName = fileName)
            }

            val routeText = fileBytes.toString(Charsets.UTF_8)
            return when {
                fileName.hasExtension("kml") || routeText.contains("<kml", ignoreCase = true) -> {
                    KmlRouteParser.parse(routeText, fileName = fileName)
                }
                // Before the GPX fallback: a TCX is XML and used to fall through to the GPX parser.
                fileName.hasExtension("tcx") || TcxRouteParser.looksLikeTcx(routeText) -> {
                    TcxRouteParser.parse(routeText, fileName = fileName)
                }
                else -> parse(routeText, fileName = fileName)
            }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Throwable) {
            throw IllegalArgumentException("Activity file is not a valid GPX, KML, KMZ, TCX, or FIT file.", error)
        }
    }

    fun parse(gpxText: String, fileName: String? = null): RouteFileImport =
        GpxRouteParser.parse(gpxText, fileName = fileName)
}

private fun Uri.displayName(context: Context): String? {
    context.contentResolver.query(this, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) {
                return cursor.getString(index)
            }
        }
    return lastPathSegment
}
