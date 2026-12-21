package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import tech.mmarca.openvitals.R
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer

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
)

@Singleton
class RouteFileImporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val elevationCorrector: RouteElevationCorrector,
) {
    suspend fun import(uri: Uri): RouteFileImport = withContext(Dispatchers.IO) {
        val fileName = uri.displayName(context)
        val routeBytes = context.contentResolver.openInputStream(uri)
            ?.use { it.readBytesBounded(MaxRouteFileBytes, "Activity file is too large.") }
            ?: throw IllegalArgumentException("Unable to read activity file.")

        if (fileName.hasExtension("zip")) {
            val entries = routeBytes.workoutEntries().take(2).toList()
            require(entries.size == 1) {
                context.getString(
                    R.string.route_import_zip_needs_bulk,
                    context.getString(R.string.settings_route_import_bulk_action),
                    context.getString(R.string.settings_data_transfer_group_title),
                )
            }
            return@withContext importEntry(entries.single())
        }
        elevationCorrector.correct(RouteFileParser.parseFile(routeBytes, fileName = fileName))
    }

    internal suspend fun isActivityArchive(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        uri.displayName(context).hasExtension("zip")
    }

    internal fun archiveEntries(uri: Uri): Flow<RouteArchiveEntry> = flow {
        val bytes = requireNotNull(context.contentResolver.openInputStream(uri)).use {
            it.readBytesBounded(MaxRouteFileBytes, "Activity file is too large.")
        }
        emitAll(bytes.workoutEntries())
    }.flowOn(Dispatchers.IO).buffer(0)

    internal suspend fun importEntry(entry: RouteArchiveEntry): RouteFileImport = withContext(Dispatchers.IO) {
        require(!entry.bytes.isZipArchive() || entry.name.hasExtension("kmz"))
        elevationCorrector.correct(RouteFileParser.parseFile(entry.bytes, entry.name))
    }

    internal suspend fun entryHrv(entry: RouteArchiveEntry): List<FitHrvReading> = withContext(Dispatchers.IO) {
        wellnessReadings(entry.bytes)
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
        wellnessReadings(bytes)
    }

    private fun wellnessReadings(bytes: ByteArray): List<FitHrvReading> {
        if (!bytes.isFitFile()) return emptyList()
        return runCatching { FitRouteParser.parseWellnessHrv(bytes) }.getOrDefault(emptyList())
    }
}

internal object RouteFileParser {
    /** 96 bits of the digest: far past any collision among one person's files, and short in a client id. */
    private const val ContentKeyBytes = 12

    fun parseFile(fileBytes: ByteArray, fileName: String? = null): RouteFileImport =
        parseFileContent(fileBytes, fileName).copy(contentKey = fileBytes.contentKey())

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
