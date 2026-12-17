package tech.mmarca.openvitals.features.activity.autoexport

import android.content.Context
import android.net.Uri
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest

@Singleton
class WorkoutAutoExporter @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val resolver get() = context.contentResolver
    private val journal by lazy { context.workoutExportJournal() }
    private val stateLock = Mutex()
    private val deliveryLock = Mutex()
    private val mutableState = MutableStateFlow<WorkoutExportState?>(null)
    internal val state = mutableState.asStateFlow()

    internal suspend fun refresh(): Unit = withContext(Dispatchers.IO) {
        stateLock.withLock { load() }
    }

    /** Called only after a new recording is saved, never as part of the Health Connect write. */
    internal suspend fun capture(savedId: String, request: ActivityWriteRequest) {
        withContext(NonCancellable + Dispatchers.IO) {
            stateLock.withLock {
                try {
                    val current = load()
                    val folder = current.folder?.takeIf { current.enabled } ?: return@withLock
                    val id = workoutExportId(savedId)
                    if (current.pending.any { it.id == id }) return@withLock
                    if (current.format.includesRoute && request.routePoints.isEmpty()) {
                        save(current.copy(lastResult = WorkoutExportStatus.NO_ROUTE))
                        return@withLock
                    }
                    val space = MaxPendingBytes - current.pending.sumOf { journal.payload(it.id).length() }
                    if (current.pending.size >= MaxPendingJobs || space <= 0) throw IOException()

                    // Schedule before persisting the job. The worker cannot read the journal until capture unlocks.
                    schedule(id, ExistingWorkPolicy.KEEP)
                    val job = PendingWorkoutExport(id, folder, current.format, request.startTime.toEpochMilli())
                    save(current.copy(
                        pending = current.pending + job,
                        lastResult = WorkoutExportStatus.QUEUED,
                    ))
                    journal.stage(id, minOf(space, MaxWorkoutBytes)) { output ->
                        current.format.write(request, context.packageName, output, current.hideEndpoints && current.format.includesRoute)
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    mutableState.value?.copy(lastResult = WorkoutExportStatus.CAPTURE_FAILED)?.let { failed ->
                        // An internal storage failure can also prevent the status write.
                        runCatching { save(failed) }.onFailure { mutableState.value = failed }
                    }
                }
            }
        }
    }

    internal suspend fun selectFolder(uri: Uri, forJobId: String? = null): Unit = withContext(Dispatchers.IO) {
        stateLock.withLock {
            val current = load()
            val selected = uri.toString()
            if (!uri.isLocalWorkoutExportTree()) throw WorkoutExportFolderUnavailable()
            if (forJobId != null && current.pending.none { it.id == forJobId && it.folder == selected }) {
                throw WorkoutExportFolderUnavailable()
            }
            LocalTreeGrants.changes.withLock {
                resolver.takePersistableUriPermission(uri, LocalTreeGrants.Flags)
                try {
                    folder(selected).checkAccess()
                    if (forJobId == null) save(current.copy(folder = selected))
                } catch (error: Exception) {
                    LocalTreeGrants.releaseIfUnused(context, uri)
                    throw error
                }
                if (forJobId == null) current.folder?.let { LocalTreeGrants.releaseIfUnused(context, Uri.parse(it)) }
            }
        }
    }

    internal suspend fun setFormat(format: WorkoutAutoExportFormat) = withContext(Dispatchers.IO) {
        stateLock.withLock { save(load().copy(format = format)) }
    }

    internal suspend fun setHideEndpoints(hide: Boolean) = withContext(Dispatchers.IO) {
        stateLock.withLock {
            val current = load()
            check(current.pending.isEmpty())
            save(current.copy(hideEndpoints = hide))
        }
    }

    internal suspend fun setEnabled(enabled: Boolean): Unit = withContext(NonCancellable + Dispatchers.IO) {
        if (enabled) {
            stateLock.withLock {
                val current = load()
                folder(current.folder ?: throw WorkoutExportFolderUnavailable()).checkAccess()
                save(current.copy(enabled = true))
            }
        } else {
            deliveryLock.withLock {
                stateLock.withLock {
                    val current = load()
                    val off = WorkoutExportState()
                    save(off)
                    journal.removeOrphanPayloads(off)
                    LocalTreeGrants.changes.withLock {
                        (current.pending.map { it.folder } + listOfNotNull(current.folder)).distinct()
                            .forEach { LocalTreeGrants.releaseIfUnused(context, Uri.parse(it)) }
                    }
                }
            }
        }
    }

    internal suspend fun retry(id: String): Unit = withContext(Dispatchers.IO) {
        stateLock.withLock {
            val current = load()
            val job = current.pending.firstOrNull { it.id == id && it.status != WorkoutExportStatus.QUEUED }
                ?: return@withLock
            if (!current.enabled) return@withLock
            // The previous worker may still be recording its WorkManager result.
            schedule(id, ExistingWorkPolicy.APPEND_OR_REPLACE)
            val queued = current.withJob(job.copy(status = WorkoutExportStatus.QUEUED))
            save(queued.copy(lastResult = WorkoutExportStatus.QUEUED))
        }
    }

    internal suspend fun deliver(id: String): Unit = withContext(Dispatchers.IO) {
        deliveryLock.withLock delivery@{
            val job = stateLock.withLock {
                load().takeIf { it.enabled }?.pending?.firstOrNull { it.id == id && it.status == WorkoutExportStatus.QUEUED }
            } ?: return@delivery
            val payload = journal.payload(id)
            val result = if (payload.isFile) deliver(job, payload) else WorkoutExportStatus.CAPTURE_FAILED
            stateLock.withLock {
                val current = load()
                if (result == WorkoutExportStatus.EXPORTED || result == WorkoutExportStatus.CAPTURE_FAILED) {
                    val next = current.copy(
                        pending = current.pending.filterNot { it.id == id },
                        lastResult = if (result == WorkoutExportStatus.CAPTURE_FAILED ||
                            current.lastResult == WorkoutExportStatus.QUEUED
                        ) result else current.lastResult,
                    )
                    save(next)
                    payload.delete()
                    withContext(NonCancellable) {
                        LocalTreeGrants.changes.withLock { LocalTreeGrants.releaseIfUnused(context, Uri.parse(job.folder)) }
                    }
                } else {
                    val updated = current.pending.first { it.id == id }.copy(status = result)
                    save(current.withJob(updated))
                }
            }
        }
    }

    private suspend fun deliver(job: PendingWorkoutExport, payload: File): WorkoutExportStatus = try {
        val destination = folder(job.folder)
        try {
            destination.checkAccess()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            throw WorkoutExportFolderUnavailable()
        }
        deliverWorkoutExport(job, payload, destination) { checkpoint ->
            stateLock.withLock { save(load().withJob(checkpoint)) }
        }
        WorkoutExportStatus.EXPORTED
    } catch (error: Exception) {
        when (error) {
            is CancellationException -> throw error
            is WorkoutExportFolderUnavailable, is SecurityException -> WorkoutExportStatus.FOLDER_UNAVAILABLE
            is WorkoutExportConflict -> WorkoutExportStatus.CONFLICT
            else -> WorkoutExportStatus.WRITE_FAILED
        }
    }

    private fun folder(tree: String): LocalWorkoutExportFolder {
        val uri = Uri.parse(tree)
        if (!uri.isLocalWorkoutExportTree()) throw WorkoutExportFolderUnavailable()
        return LocalWorkoutExportFolder(resolver, uri)
    }

    private fun load(): WorkoutExportState = mutableState.value ?: journal.read().also {
        journal.removeOrphanPayloads(it)
        mutableState.value = it
    }

    private fun save(value: WorkoutExportState) {
        journal.write(value)
        mutableState.value = value
    }

    private suspend fun schedule(id: String, policy: ExistingWorkPolicy) {
        val work = OneTimeWorkRequestBuilder<WorkoutAutoExportWorker>()
            .setInputData(workDataOf(WorkoutAutoExportWorker.JobIdKey to id))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("workout-auto-export-$id", policy, work).await()
    }

    private companion object {
        const val MaxPendingJobs = 8
        const val MaxWorkoutBytes = 16L * 1024 * 1024
        const val MaxPendingBytes = 64L * 1024 * 1024
    }
}
