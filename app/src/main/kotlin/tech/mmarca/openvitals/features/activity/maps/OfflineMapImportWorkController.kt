package tech.mmarca.openvitals.features.activity.maps

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

@Singleton
class OfflineMapImportWorkController @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val workManager = WorkManager.getInstance(context)

    val workInfos: Flow<List<WorkInfo>> =
        workManager.getWorkInfosForUniqueWorkFlow(OfflineMapImportWorker.UniqueWorkName)

    fun enqueue(uri: Uri) {
        persistReadPermission(uri)
        val request = OneTimeWorkRequestBuilder<OfflineMapImportWorker>()
            .setInputData(OfflineMapImportWorker.inputData(uri))
            .build()
        workManager.enqueueUniqueWork(
            OfflineMapImportWorker.UniqueWorkName,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /**
     * A map, its elevation tiles, or both, that another app handed over
     * ([handoff.OfflineMapHandoffActivity]). [deleteSources] when that app's own provider serves
     * every file: its copies go once ours are whole.
     */
    fun enqueueHandoff(mapUri: Uri?, tileUris: List<Uri>, deleteSources: Boolean) {
        val input = Data.Builder()
            .putStringArray(OfflineMapImportWorker.KeyTileUris, tileUris.map(Uri::toString).toTypedArray())
            .putBoolean(OfflineMapImportWorker.KeyDeleteSources, deleteSources)
        mapUri?.let { input.putString(OfflineMapImportWorker.KeyInputUri, it.toString()) }
        val request = OneTimeWorkRequestBuilder<OfflineMapImportWorker>()
            .setInputData(input.build())
            .build()
        workManager.enqueueUniqueWork(
            OfflineMapImportWorker.UniqueWorkName,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /** An import runs or waits: a second one would be dropped, so a hand-off says so instead. */
    suspend fun isImporting(): Boolean = workInfos.first().any { !it.state.isFinished }

    fun progressFor(workInfo: WorkInfo): OfflineMapImportProgress? =
        OfflineMapImportWorker.progressFromData(
            if (workInfo.state.isFinished) workInfo.outputData else workInfo.progress,
        )

    fun resultFor(workInfo: WorkInfo): OfflineMapImportResult? =
        OfflineMapImportWorker.resultFromData(workInfo.outputData)

    fun errorFor(workInfo: WorkInfo): String? =
        workInfo.outputData.getString(OfflineMapImportWorker.KeyError)

    private fun persistReadPermission(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }
}
