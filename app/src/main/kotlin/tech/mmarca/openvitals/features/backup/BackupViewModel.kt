package tech.mmarca.openvitals.features.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.BuildConfig
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.features.devicesync.DeviceSyncStores
import tech.mmarca.openvitals.features.devicesync.SyncRange
import tech.mmarca.openvitals.features.devicesync.healthReadPermission
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore
import tech.mmarca.openvitals.features.devicesync.store.CompositeSyncStore
import tech.mmarca.openvitals.features.devicesync.store.FileSyncTypes
import tech.mmarca.openvitals.features.devicesync.syncableTypePermissionSuffix
import tech.mmarca.openvitals.features.devicesync.window
import tech.mmarca.openvitals.features.homewidgets.refreshPlacedHomeWidgets
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingController

/**
 * The backup screen: one encrypted file out, one back in. The work runs in this screen's scope,
 * so leaving the screen stops it; an export that stops takes its half-written file with it.
 * [BackupForegroundService] holds the foreground slot meanwhile, so switching to another app
 * does not end it. A live recording holds that slot, and the backup refuses to start.
 *
 * The password is held here only between opening a file and restoring it, and is never logged,
 * saved, or put in the screen's state.
 */
@HiltViewModel
class BackupViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val stores: DeviceSyncStores,
    private val settings: BackupSettings,
    private val documents: BackupDocuments,
    private val recordingController: ActivityRecordingController,
    private val dispatchers: DispatcherProvider,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

    private var job: Job? = null
    private var restoreUri: Uri? = null
    private var restorePassword: String? = null
    private var contents: BackupContents? = null
    private var foregroundStartedByUs = false

    // Bumped by each start and each reset, so a run that is winding down cannot stop the next one's service.
    private var run = 0

    init {
        refreshAccess()
    }

    /** The Health Connect permissions the grant prompt asks for. */
    fun healthPermissionsToRequest(): Set<String> = stores.healthPermissionsToRequest()

    /** Re-reads what this phone may read and write; call after a permission request returns. */
    fun refreshAccess() {
        viewModelScope.launch {
            val access = stores.typeAccess() ?: return@launch
            // The settings are the app's own: no grant stands between them and a backup.
            val available = access.readWrite + SettingsBackupTypes.all
            val asked = stores.healthPermissionsToRequest()
            // A type counts as missing when it can be asked for and one half is not held.
            val missing = syncableTypePermissionSuffix.any { (type, suffix) -> healthReadPermission(suffix) in asked && type !in available }
            val fileBytes = stores.heldFileBytes()
            _uiState.update { state ->
                state.copy(
                    exportableTypes = access.readable + SettingsBackupTypes.all,
                    availableTypes = available,
                    accessMissing = missing,
                    heldFileBytes = fileBytes,
                    preview = contents?.let { preview(it, available) } ?: state.preview,
                )
            }
        }
    }

    /** The name the save dialog offers. */
    fun suggestedFileName(today: LocalDate = LocalDate.now()): String = "openvitals-$today.${BackupFormat.FileExtension}"

    fun beginExport() = _uiState.update { it.copy(step = BackupStep.EXPORT_PASSWORD, error = null) }

    fun setIncludeData(include: Boolean) = _uiState.update { it.copy(includeData = include) }

    fun setIncludeSettings(include: Boolean) = _uiState.update { it.copy(includeSettings = include) }

    fun setIncludeFiles(include: Boolean) = _uiState.update { it.copy(includeFiles = include) }

    fun setRestoreData(restore: Boolean) = _uiState.update { it.copy(restoreData = restore) }

    fun setRestoreSettings(restore: Boolean) = _uiState.update { it.copy(restoreSettings = restore) }

    /** Starts the app again after a restore of settings. */
    fun restartApp() = settings.restartApp()

    fun setOverwriteExisting(overwrite: Boolean) = _uiState.update { it.copy(overwriteExisting = overwrite) }

    /** Writes the backup to [uri], the place the user just chose, under [password]. */
    fun export(uri: Uri, password: String) {
        if (job?.isActive == true) return
        val state = _uiState.value
        // Whatever can be read goes in, also what this phone may not write: another phone may.
        val available = state.exportableTypes ?: return
        val types = available.filterTo(mutableSetOf()) { type ->
            when (type) {
                in SettingsBackupTypes.all -> state.includeSettings
                in FileSyncTypes.all -> state.includeFiles
                else -> state.includeData
            }
        }
        if (types.isEmpty()) return
        if (!begin(BackupTask.EXPORTING, BackupStep.EXPORT_PASSWORD)) return
        val mine = run
        job = viewModelScope.launch {
            try {
                val window = SyncRange.ALL.window()
                val counts = withContext(dispatchers.io) {
                    documents.write(uri).use { output ->
                        val writer = BackupWriter(
                            output = output,
                            password = password,
                            manifest = BackupManifest(
                                createdAtMillis = Instant.now().toEpochMilli(),
                                appVersionName = BuildConfig.VERSION_NAME,
                                appVersionCode = BuildConfig.VERSION_CODE.toLong(),
                                recordTypes = types.toList(),
                            ),
                        )
                        val sessionStores = stores.create(window.first, window.second, rewriteExisting = false)
                        exportBackup(withSettings(sessionStores.all, types), sessionStores.files, types, writer, ::onProgress)
                    }
                }
                Log.i(TAG, "export done: ${counts.values.sum()} items of ${counts.size} types")
                _uiState.update {
                    it.copy(step = BackupStep.EXPORT_DONE, task = null, rows = backupCategoryRows(counts, counts.keys))
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable + dispatchers.io) { documents.discard(uri) }
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "export failed: ${e.javaClass.simpleName}")
                withContext(dispatchers.io) { documents.discard(uri) }
                _uiState.update { it.copy(step = BackupStep.EXPORT_PASSWORD, task = null, error = BackupError.WRITE_FAILED) }
            } finally {
                if (mine == run) stopForegroundIfOurs()
            }
        }
    }

    /** The picker made [uri] and no export will fill it. */
    fun abandonExport(uri: Uri) {
        viewModelScope.launch { withContext(dispatchers.io) { documents.discard(uri) } }
    }

    /** The user picked [uri] to restore from. Its password comes next. */
    fun chooseRestoreFile(uri: Uri) {
        restoreUri = uri
        _uiState.update { it.copy(step = BackupStep.RESTORE_PASSWORD, error = null) }
    }

    /**
     * Opens the picked file with [password] and reads all of it, writing nothing. The preview
     * shows only when the whole file opened, so a wrong password or a damaged file ends here.
     */
    fun openBackup(password: String) {
        if (job?.isActive == true) return
        val uri = restoreUri ?: return
        if (!begin(BackupTask.CHECKING, BackupStep.RESTORE_PASSWORD)) return
        val mine = run
        job = viewModelScope.launch {
            try {
                val read = withContext(dispatchers.io) {
                    documents.read(uri).use { input -> readBackupContents(BackupReader.open(input, password), ::onProgress) }
                }
                contents = read
                restorePassword = password
                _uiState.update { state ->
                    state.copy(step = BackupStep.RESTORE_PREVIEW, task = null, preview = preview(read, state.availableTypes.orEmpty()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupFormatException) {
                _uiState.update { it.copy(step = BackupStep.RESTORE_PASSWORD, task = null, error = e.failure.toError()) }
            } catch (e: Exception) {
                Log.w(TAG, "open failed: ${e.javaClass.simpleName}")
                _uiState.update { it.copy(step = BackupStep.RESTORE_PASSWORD, task = null, error = BackupError.READ_FAILED) }
            } finally {
                if (mine == run) stopForegroundIfOurs()
            }
        }
    }

    /** Writes the opened backup into this phone. */
    fun restore() {
        if (job?.isActive == true) return
        val uri = restoreUri ?: return
        val password = restorePassword ?: return
        val read = contents ?: return
        val state = _uiState.value
        // What the user left out is not part of this restore, and not counted as not restored.
        fun chosen(type: String) = if (type in SettingsBackupTypes.all) state.restoreSettings else state.restoreData
        val available = state.availableTypes.orEmpty().filterTo(mutableSetOf(), ::chosen)
        if (available.isEmpty()) return
        if (!begin(BackupTask.RESTORING, BackupStep.RESTORE_PREVIEW)) return
        val mine = run
        job = viewModelScope.launch {
            try {
                val window = SyncRange.ALL.window()
                val sessionStores = stores.create(window.first, window.second, state.overwriteExisting)
                val tallies = withContext(dispatchers.io) {
                    documents.read(uri).use { input ->
                        restoreBackup(BackupReader.open(input, password), withSettings(sessionStores.all, available), available, state.overwriteExisting, ::onProgress)
                    }
                }
                Log.i(TAG, "restore done: added=${tallies.values.sumOf { it.added }} of ${read.countsByType.values.sum()}")
                // Records just arrived; the widgets must not stay on the numbers from before.
                runCatching { refreshPlacedHomeWidgets(context) }
                val settingsRestored = (tallies[SettingsBackupTypes.SETTING]?.added ?: 0) > 0
                if (settingsRestored) runCatching { settings.onRestored() }
                forgetFile()
                _uiState.update {
                    it.copy(
                        step = BackupStep.RESTORE_DONE,
                        task = null,
                        rows = backupCategoryRows(read.countsByType.filterKeys(::chosen), available, tallies.filterKeys(::chosen)),
                        medicalHeldBack = sessionStores.medical.heldBack != null,
                        settingsRestored = settingsRestored,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "restore failed: ${e.javaClass.simpleName}")
                _uiState.update { it.copy(step = BackupStep.RESTORE_PREVIEW, task = null, error = BackupError.RESTORE_STOPPED) }
            } finally {
                if (mine == run) stopForegroundIfOurs()
            }
        }
    }

    /** Stops whatever runs and goes back to the start. */
    fun reset() {
        job?.cancel()
        job = null
        run += 1
        stopForegroundIfOurs()
        forgetFile()
        _uiState.update {
            BackupUiState(
                exportableTypes = it.exportableTypes,
                availableTypes = it.availableTypes,
                accessMissing = it.accessMissing,
                heldFileBytes = it.heldFileBytes,
            )
        }
    }

    override fun onCleared() {
        stopForegroundIfOurs()
        forgetFile()
        super.onCleared()
    }

    /**
     * Moves to the working step for [task] and takes the foreground slot. False, with the
     * reason on [stayOn], while an activity recording holds that slot.
     */
    private fun begin(task: BackupTask, stayOn: BackupStep): Boolean {
        if (recordingController.state.value.isActive) {
            _uiState.update { it.copy(step = stayOn, error = BackupError.RECORDING_ACTIVE) }
            return false
        }
        run += 1
        _uiState.update { it.copy(step = BackupStep.WORKING, task = task, processed = 0, error = null) }
        // Best effort: without it the work still runs, and stops if Android stops the app.
        foregroundStartedByUs = BackupForegroundService.start(context, task)
        return true
    }

    /** [all] with the settings beside it. Phone sync builds [all] and carries no settings. */
    private fun withSettings(all: SyncRecordStore, types: Set<String>): SyncRecordStore = CompositeSyncStore(
        listOf(SettingsBackupTypes.all to settings.store(), (types - SettingsBackupTypes.all) to all),
    )

    private fun stopForegroundIfOurs() {
        if (!foregroundStartedByUs) return
        foregroundStartedByUs = false
        BackupForegroundService.stop(context)
    }

    private fun forgetFile() {
        restoreUri = null
        restorePassword = null
        contents = null
    }

    private fun onProgress(processed: Int) = _uiState.update { it.copy(processed = processed) }

    private fun preview(read: BackupContents, available: Set<String>) = BackupPreview(
        createdAtMillis = read.manifest.createdAtMillis,
        appVersionName = read.manifest.appVersionName,
        rows = backupCategoryRows(read.countsByType, available),
    )

    private fun BackupFailure.toError(): BackupError = when (this) {
        BackupFailure.NOT_A_BACKUP -> BackupError.NOT_A_BACKUP
        BackupFailure.NEWER_VERSION -> BackupError.NEWER_VERSION
        BackupFailure.WRONG_PASSWORD -> BackupError.WRONG_PASSWORD
        BackupFailure.DAMAGED -> BackupError.DAMAGED
    }

    private companion object {
        const val TAG = "Backup"
    }
}
