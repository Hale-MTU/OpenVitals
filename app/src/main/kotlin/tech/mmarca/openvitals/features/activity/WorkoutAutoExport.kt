package tech.mmarca.openvitals.features.activity

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.core.presentation.isPermissionFailure
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync
import tech.mmarca.openvitals.data.repository.contract.RecordingPreferences
import tech.mmarca.openvitals.healthconnect.HealthConnectManager

/** What came of the last recording's export. */
internal enum class WorkoutAutoExportResult {
    SAVED,

    /** The workout was read, has no route, and the format needs one. */
    NO_ROUTE,

    /** The app may not read workouts. */
    NO_PERMISSION,

    /** In the background without the grant for it, where other apps' data is left out of every answer. */
    IN_BACKGROUND,

    /** Health Connect is paused or refuses, or has not taken all of the workout yet. */
    NOT_READ,

    /** The file could not be written to the folder. */
    NOT_WRITTEN,
}

internal val ReadWorkoutsPermission = HealthPermission.getReadPermission(ExerciseSessionRecord::class)

/** [folder] is the tree the user picked, null while the automatic export is off. */
internal data class WorkoutAutoExportState(
    val folder: String? = null,
    val format: WorkoutFileFormat = WorkoutFileFormat.FIT,
    val lastResult: WorkoutAutoExportResult? = null,
)

/**
 * Writes a file for each phone recording once it is saved, to a folder the user picked. Off until
 * then. The file is the one the bulk export writes: the workout is read back from the local copy,
 * so nothing of it waits anywhere in between. One that fails is not tried again: the result shows
 * in Settings, and the workout's own export is there for it.
 *
 * The settings have a file of their own. The access to the folder belongs to this phone, so
 * neither a backup nor a transfer to another one carries it.
 */
@Singleton
internal class WorkoutAutoExport @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val files: ActivityWorkoutFitFile,
    private val recordingPreferences: RecordingPreferences,
    private val healthConnect: HealthConnectManager,
    private val mirrorSync: MirrorSync,
) {
    private val preferences = context.workoutAutoExportPreferences()
    private val _state = MutableStateFlow(
        WorkoutAutoExportState(
            folder = preferences.getString(KeyFolder, null),
            format = WorkoutFileFormat.entries.firstOrNull { it.name == preferences.getString(KeyFormat, null) }
                ?: WorkoutFileFormat.FIT,
            lastResult = WorkoutAutoExportResult.entries.firstOrNull { it.name == preferences.getString(KeyLastResult, null) },
        ),
    )
    val state: StateFlow<WorkoutAutoExportState> = _state.asStateFlow()

    /** Turns the export on, or moves it. Nothing changes when Android gives no lasting access to [tree]. */
    fun chooseFolder(tree: Uri) {
        val previous = _state.value.folder
        if (runCatching { context.contentResolver.takePersistableUriPermission(tree, FolderAccess) }.isFailure) return
        change { it.copy(folder = tree.toString(), lastResult = null) }
        if (previous != tree.toString()) release(previous)
    }

    fun turnOff() {
        val previous = _state.value.folder
        change { it.copy(folder = null, lastResult = null) }
        release(previous)
    }

    fun setFormat(format: WorkoutFileFormat) = change { it.copy(format = format) }

    suspend fun export(workoutId: String) {
        val (folder, format) = _state.value
        if (folder == null) return
        val result = try {
            withContext(Dispatchers.IO) { write(workoutId, folder, format) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Automatic workout export failed", error)
            WorkoutAutoExportResult.NOT_WRITTEN
        }
        // Turned off or moved in the meantime: the result is no longer about what Settings shows.
        change { if (it.folder == folder) it.copy(lastResult = result) else it }
    }

    private suspend fun write(workoutId: String, folder: String, format: WorkoutFileFormat): WorkoutAutoExportResult {
        val staged = File.createTempFile("workout-auto-", null, context.cacheDir)
        try {
            val gap = recordingPreferences.activityRecordingPreferences().routeGapMeters
            val name = try {
                whatStopsReading(workoutId)?.let { return it }
                val name = runCatchingCancellable { files.write(workoutId, format, gap, staged) }
                // The app may have been left while it was read, also by a read that failed later.
                if (!healthConnect.readOtherAppsDataUntilNow()) {
                    mirrorSync.forgetWorkoutTotals(workoutId)
                    return WorkoutAutoExportResult.IN_BACKGROUND
                }
                name.getOrThrow() ?: return WorkoutAutoExportResult.NO_ROUTE
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Workout not read for its export", error)
                return if (error.isPermissionFailure()) WorkoutAutoExportResult.NO_PERMISSION else WorkoutAutoExportResult.NOT_READ
            }
            context.contentResolver.writeNewWorkoutFile(Uri.parse(folder), format.mimeType, name, staged)
            return WorkoutAutoExportResult.SAVED
        } finally {
            staged.delete()
        }
    }

    /** Why a file written now would lack something, or null. The reads themselves do not say so. */
    private suspend fun whatStopsReading(workoutId: String): WorkoutAutoExportResult? = when {
        !healthConnect.hasPermission(ReadWorkoutsPermission) -> WorkoutAutoExportResult.NO_PERMISSION
        !mirrorSync.pushWorkout(workoutId) -> WorkoutAutoExportResult.NOT_READ
        !healthConnect.readsOtherAppsDataNow() -> WorkoutAutoExportResult.IN_BACKGROUND
        else -> null
    }

    /** Settings and the worker both write. */
    @Synchronized
    private fun change(block: (WorkoutAutoExportState) -> WorkoutAutoExportState) {
        val state = block(_state.value)
        preferences.edit {
            putString(KeyFolder, state.folder)
            putString(KeyFormat, state.format.name)
            putString(KeyLastResult, state.lastResult?.name)
        }
        _state.value = state
    }

    private fun release(folder: String?) {
        if (folder == null) return
        runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(folder), FolderAccess) }
    }

    private companion object {
        const val TAG = "WorkoutAutoExport"
        const val FolderAccess = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

/**
 * A phone recording was saved as [workoutId]. A worker writes its file, so leaving the app does not
 * stop it. The workout is saved whatever happens here.
 */
internal fun Context.exportSavedRecording(workoutId: String) {
    if (workoutAutoExportPreferences().getString(KeyFolder, null) == null) return
    runCatching {
        WorkManager.getInstance(this).enqueue(
            OneTimeWorkRequestBuilder<WorkoutAutoExportWorker>().setInputData(workDataOf(KeyWorkoutId to workoutId)).build(),
        )
    }.onFailure { Log.w("WorkoutAutoExport", "Automatic workout export not scheduled", it) }
}

/** Always succeeds: a failed export is shown in Settings, not repeated. */
class WorkoutAutoExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        inputData.getString(KeyWorkoutId)?.let { id ->
            EntryPointAccessors.fromApplication(applicationContext, WorkoutAutoExportEntryPoint::class.java)
                .workoutAutoExport().export(id)
        }
        return Result.success()
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface WorkoutAutoExportEntryPoint {
    fun workoutAutoExport(): WorkoutAutoExport
}

private fun Context.workoutAutoExportPreferences() =
    getSharedPreferences(WorkoutAutoExportPreferencesName, Context.MODE_PRIVATE)

internal const val WorkoutAutoExportPreferencesName = "workout_auto_export"
private const val KeyFolder = "folder"
private const val KeyFormat = "format"
private const val KeyLastResult = "last_result"
private const val KeyWorkoutId = "workout_id"
