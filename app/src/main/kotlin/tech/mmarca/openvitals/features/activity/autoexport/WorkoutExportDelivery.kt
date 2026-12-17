package tech.mmarca.openvitals.features.activity.autoexport

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException

internal enum class WorkoutExportStatus {
    QUEUED, EXPORTED, NO_ROUTE, CAPTURE_FAILED, FOLDER_UNAVAILABLE, WRITE_FAILED, CONFLICT,
}

internal data class PendingWorkoutExport(
    val id: String,
    val folder: String,
    val format: WorkoutAutoExportFormat,
    val recordedAtMillis: Long,
    val status: WorkoutExportStatus = WorkoutExportStatus.QUEUED,
    val publishing: Boolean = false,
) {
    val fileName: String get() = "openvitals-workout-$id.${format.extension}"
}

internal interface WorkoutExportFolder {
    fun find(name: String): String?
    fun createFinal(name: String): String
    fun writeFreshFinal(id: String, payload: File)
    fun matches(id: String, payload: File): Boolean
}

internal class WorkoutExportConflict : IOException()
internal class WorkoutExportFolderUnavailable : IOException()

internal fun WorkoutExportFolder.publishFreshWorkoutFile(name: String, payload: File): String {
    if (find(name) != null) throw WorkoutExportConflict()
    val id = createFinal(name)
    if (find(name) != id) throw WorkoutExportConflict()
    writeFreshFinal(id, payload)
    return id
}

internal suspend fun deliverWorkoutExport(
    job: PendingWorkoutExport,
    payload: File,
    folder: WorkoutExportFolder,
    checkpoint: suspend (PendingWorkoutExport) -> Unit,
) {
    var publicationMayHaveStarted = job.publishing
    try {
        val finalId = folder.find(job.fileName) ?: run {
            if (publicationMayHaveStarted) throw WorkoutExportConflict()

            // If creation or copying is interrupted, recovery may verify that name but never recreate it.
            checkpoint(job.copy(publishing = true))
            publicationMayHaveStarted = true
            folder.publishFreshWorkoutFile(job.fileName, payload)
        }
        if (!folder.matches(finalId, payload) || folder.find(job.fileName) != finalId) throw WorkoutExportConflict()
    } catch (error: Exception) {
        if (!publicationMayHaveStarted || error is CancellationException || error is SecurityException ||
            error is WorkoutExportFolderUnavailable || error is WorkoutExportConflict
        ) throw error
        throw WorkoutExportConflict()
    }
}
