package tech.mmarca.openvitals.features.activity

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.isPermissionFailure
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.data.repository.contract.RecordingPreferences
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.withStrictHealthConnectReads

internal data class BulkWorkoutExportRequest(
    val ids: List<String>?,
    val format: WorkoutFileFormat,
    val zip: Boolean,
)

internal data class BulkWorkoutExportResult(val saved: Int = 0, val skipped: Int = 0, val failed: Int = 0)

internal data class BulkWorkoutExportState(
    val busy: Boolean = false,
    val result: BulkWorkoutExportResult? = null,
    val error: ScreenError? = null,
)

@HiltViewModel
internal class BulkWorkoutExportViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val activities: ActivityRepository,
    private val files: ActivityWorkoutFitFile,
    private val preferences: RecordingPreferences,
) : ViewModel() {
    private val mutableState = MutableStateFlow(BulkWorkoutExportState())
    val state = mutableState.asStateFlow()
    private var pending: BulkWorkoutExportRequest? = null
    private var exportJob: Job? = null

    fun cancel() { exportJob?.cancel() }

    fun prepare(request: BulkWorkoutExportRequest): Boolean {
        if (mutableState.value.busy || pending != null) return false
        pending = request
        mutableState.value = BulkWorkoutExportState()
        return true
    }

    fun pickerFailed(error: Exception) {
        pending = null
        mutableState.value = BulkWorkoutExportState(error = error.toScreenError())
    }

    fun onFolderPicked(tree: Uri?) {
        val request = pending
        pending = null
        if (tree == null || mutableState.value.busy) return
        // Process death while the picker was open loses the request. Never guess its scope.
        if (request == null) return
        mutableState.value = BulkWorkoutExportState(busy = true)
        exportJob = viewModelScope.launch {
            try {
                export(tree, request)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.value = mutableState.value.copy(error = error.toScreenError())
            } finally {
                mutableState.value = mutableState.value.copy(busy = false)
            }
        }
    }

    private suspend fun export(tree: Uri, request: BulkWorkoutExportRequest) = withContext(Dispatchers.IO) {
        val ids = request.ids ?: activities.loadWorkoutExportIds()
        val gap = preferences.activityRecordingPreferences().routeGapMeters
        val directory = createTempDirectory(context.cacheDir.toPath(), "workout-bulk-").toFile()
        try {
            val archiveName = "workouts-${LocalDateTime.now().format(ArchiveTimeFormatter)}.zip"
            exportWorkouts(ids, request.format, request.zip, directory, archiveName, stage = { id, file ->
                withStrictHealthConnectReads {
                    val workout = activities.loadWorkout(id) ?: return@withStrictHealthConnectReads null
                    if (!request.format.supports(workout)) return@withStrictHealthConnectReads null
                    val series = if (request.format.needsSeries) files.series(workout) else ActivityWorkoutSeries()
                    file.outputStream().use { request.format.write(workout, series, it, gap) }
                    // Named as a single export names it: the title and the start.
                    workout.exportFileName(request.format.extension, fallbackName = "workout")
                }
            }, publish = { mime, name, file ->
                context.contentResolver.writeNewWorkoutFile(tree, mime, name, file)
            }, progress = { mutableState.value = mutableState.value.copy(result = it) })
        } finally {
            directory.deleteRecursively()
        }
    }
}

/**
 * Stage one complete workout at a time. Never publish an empty or unfinished ZIP. [stage] writes the
 * workout and returns its file name, or null to skip it.
 */
internal suspend fun exportWorkouts(
    ids: List<String>,
    format: WorkoutFileFormat,
    zip: Boolean,
    directory: File,
    archiveName: String,
    stage: suspend (String, File) -> String?,
    publish: (String, String, File) -> Unit,
    progress: (BulkWorkoutExportResult) -> Unit = {},
): BulkWorkoutExportResult {
    require(!zip || format == WorkoutFileFormat.GPX)
    val names = mutableSetOf<String>()
    val payload = File(directory, "workout")
    val archive = File(directory, "workouts.zip")
    var saved = 0
    var skipped = 0
    var failed = 0
    fun report() = progress(BulkWorkoutExportResult(if (zip) 0 else saved, skipped, failed))
    val stream = if (zip) ZipOutputStream(archive.outputStream().buffered()) else null
    stream.use { out ->
        ids.distinct().forEach { id ->
            currentCoroutineContext().ensureActive()
            val name = try {
                val staged = stage(id, payload)
                if (staged == null) {
                    skipped++
                    report()
                    return@forEach
                }
                currentCoroutineContext().ensureActive()
                names.unique(staged).also { if (out == null) publish(format.mimeType, it, payload) }
            } catch (error: Exception) {
                // A missing record or an invalid field spoils one file. A refusal stops the batch.
                val fileFailure = error is IOException || error is IllegalArgumentException || error is NoSuchElementException
                if (!fileFailure || error.isPermissionFailure() || HealthConnectRateLimitBackoff.isRateLimitFailure(error)) {
                    throw error
                }
                failed++
                report()
                return@forEach
            }
            if (out != null) {
                out.putNextEntry(ZipEntry(name))
                payload.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
            saved++
            if (!zip) report()
        }
    }
    currentCoroutineContext().ensureActive()
    if (zip && saved > 0) publish("application/zip", archiveName, archive)
    return BulkWorkoutExportResult(saved, skipped, failed).also(progress)
}

/** [name], else "name (2).ext" and on: two workouts of one title and minute keep both files, and a ZIP refuses a repeated entry. */
private fun MutableSet<String>.unique(name: String): String {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    var candidate = name
    var copy = 2
    while (!add(candidate)) candidate = "${name.substring(0, dot)} (${copy++})${name.substring(dot)}"
    return candidate
}

private val ArchiveTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)
