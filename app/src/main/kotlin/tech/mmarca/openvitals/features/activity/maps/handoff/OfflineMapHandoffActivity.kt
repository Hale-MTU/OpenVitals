package tech.mmarca.openvitals.features.activity.maps.handoff

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.features.activity.maps.OfflineMapImportWorkController
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

/**
 * Takes a map and its elevation tiles from another app, OpenBridge in the first place: OpenVitals
 * has no internet access, so a map downloaded on the phone comes through here, as the file picker's
 * would. Started for a result with the files as `content://` URIs and a read grant; the user says
 * yes, the import runs in the background ([OfflineMapImportWorkController.enqueueHandoff]).
 *
 * Only files the calling app's own provider serves are taken: never a `file://` path, never a URI of
 * another app's or of OpenVitals' own provider. With the write grant OpenBridge gives, each of its
 * files is deleted there once OpenVitals has its copy.
 */
@AndroidEntryPoint
class OfflineMapHandoffActivity : AppCompatActivity() {

    @Inject lateinit var preferencesRepository: PreferencesRepository

    @Inject lateinit var importWorkController: OfflineMapImportWorkController

    @Inject lateinit var dispatchers: DispatcherProvider

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val caller = callingPackage
        val offered = offeredUris(intent)
        setContent {
            val themeMode by preferencesRepository.appThemeModeFlow.collectAsStateWithLifecycle()
            val dynamicColor by preferencesRepository.dynamicColorFlow.collectAsStateWithLifecycle()
            OpenVitalsTheme(themeMode = themeMode, dynamicColor = dynamicColor) {
                var request by remember { mutableStateOf<OfflineMapHandoffRequest?>(null) }
                LaunchedEffect(Unit) {
                    request = withContext(dispatchers.io) { load(caller, offered) }
                }
                request?.let { loaded ->
                    OfflineMapHandoffDialog(
                        request = loaded,
                        onImport = {
                            importWorkController.enqueueHandoff(
                                mapUri = loaded.offer.map?.uri?.toUri(),
                                tileUris = loaded.offer.tiles.map { it.uri.toUri() },
                                deleteSources = true,
                            )
                            setResult(Activity.RESULT_OK)
                            finish()
                        },
                        onDismiss = {
                            setResult(Activity.RESULT_CANCELED)
                            finish()
                        },
                    )
                }
            }
        }
    }

    private suspend fun load(caller: String?, uris: List<Uri>): OfflineMapHandoffRequest {
        val files = if (caller == null) emptyList() else uris.filter { ownedBy(it, caller) }.mapNotNull(::describe)
        return OfflineMapHandoffRequest(
            appLabel = caller?.let(::labelOf),
            offer = OfflineMapHandoffOffer.from(files),
            busy = importWorkController.isImporting(),
        )
    }

    private fun ownedBy(uri: Uri, caller: String): Boolean {
        if (uri.scheme != "content") return false
        val authority = uri.authority ?: return false
        val provider = runCatching { packageManager.resolveContentProvider(authority, 0) }.getOrNull()
        return provider?.packageName == caller && caller != packageName
    }

    /** The provider's name and size for [uri]; null when it cannot be read, as without a grant. */
    private fun describe(uri: Uri): OfferedFile? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else -1L
                name?.takeIf { it.isNotBlank() }?.let { OfferedFile(uri.toString(), it, size) }
            }
    }.getOrNull()

    private fun labelOf(packageName: String): String? = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    }.getOrNull()

    private fun offeredUris(intent: Intent): List<Uri> {
        val fromClip = intent.clipData?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()
        val fromExtra = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        return (fromClip + fromExtra).distinct()
    }

    companion object {
        /** OpenBridge names it; the same in every OpenVitals build, whose package tells them apart. */
        const val Action = "tech.mmarca.openvitals.action.IMPORT_OFFLINE_MAPS"
    }
}

/** What the dialog shows: who offers, what OpenVitals takes of it, and whether an import already runs. */
data class OfflineMapHandoffRequest(
    val appLabel: String?,
    val offer: OfflineMapHandoffOffer,
    val busy: Boolean,
)
