package tech.mmarca.openvitals.features.activity.autoexport

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException

class WorkoutAutoExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(JobIdKey) ?: return Result.failure()
        return try {
            EntryPointAccessors.fromApplication(applicationContext, WorkoutAutoExportEntryPoint::class.java)
                .workoutAutoExporter().deliver(id)
            Result.success()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // Folder failures are journaled for explicit retry. Only a journal failure reaches here.
            Result.retry()
        }
    }

    internal companion object {
        const val JobIdKey = "jobId"
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WorkoutAutoExportEntryPoint {
    fun workoutAutoExporter(): WorkoutAutoExporter
}
