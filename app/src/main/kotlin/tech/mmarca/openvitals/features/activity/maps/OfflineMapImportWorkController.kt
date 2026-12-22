package tech.mmarca.openvitals.features.activity.maps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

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

    /** Whether the file [result] was copied from is still there and can be deleted. */
    suspend fun hasOriginal(result: OfflineMapImportResult): Boolean = withContext(Dispatchers.IO) { originalOf(result) != null }

    /** Looks at the file again first: it may have changed since it was offered. */
    suspend fun deleteOriginal(result: OfflineMapImportResult): Boolean = withContext(Dispatchers.IO) {
        val uri = originalOf(result) ?: return@withContext false
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
    }

    /**
     * The picked file, while it only takes up the phone's own storage: there, the size of the copy,
     * and OpenVitals may delete it. The picker's write grant ends with the app's task, so a file
     * from an earlier start is not found.
     */
    private fun originalOf(result: OfflineMapImportResult): Uri? = runCatching {
        val uri = result.source?.let(Uri::parse)?.takeIf(::isInPhoneStorage) ?: return null
        val mayDelete = context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (mayDelete != PackageManager.PERMISSION_GRANTED) return null
        context.contentResolver.query(uri, arrayOf(Document.COLUMN_FLAGS, Document.COLUMN_SIZE), null, null, null)?.use { cursor ->
            uri.takeIf {
                cursor.moveToFirst() && cursor.getInt(0) and Document.FLAG_SUPPORTS_DELETE != 0 &&
                    cursor.getLong(1) == result.sizeBytes
            }
        }
    }.getOrNull()

    /** Not a cloud drive, an SD card or a USB stick: deleting a file there would free nothing here. */
    private fun isInPhoneStorage(uri: Uri): Boolean = when (uri.authority) {
        "com.android.providers.downloads.documents" -> true
        "com.android.externalstorage.documents" -> DocumentsContract.getDocumentId(uri).startsWith("primary:")
        else -> false
    }

    private fun persistReadPermission(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }
}
