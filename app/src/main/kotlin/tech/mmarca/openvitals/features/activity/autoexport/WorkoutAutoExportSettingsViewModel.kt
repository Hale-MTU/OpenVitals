package tech.mmarca.openvitals.features.activity.autoexport

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.R

@HiltViewModel
internal class WorkoutAutoExportSettingsViewModel @Inject constructor(
    private val exporter: WorkoutAutoExporter,
) : ViewModel() {
    val state = exporter.state
    private val mutableAction = MutableStateFlow(WorkoutExportSettingsAction())
    val action = mutableAction.asStateFlow()
    private var pendingFolderPick: FolderPick? = null

    init {
        update { exporter.refresh() }
    }

    fun onFolderPicked(uri: Uri, jobId: String?) {
        // The card only launches one picker. Its result can arrive while a recreated VM is still loading.
        if (pendingFolderPick != null) return
        pendingFolderPick = FolderPick(uri, jobId)
        update()
    }

    fun setEnabled(enabled: Boolean) = update { exporter.setEnabled(enabled) }
    fun setFormat(format: WorkoutAutoExportFormat) = update { exporter.setFormat(format) }
    fun setHideEndpoints(hide: Boolean) = update { exporter.setHideEndpoints(hide) }
    fun retry(jobId: String) = update { exporter.retry(jobId) }

    private fun update(block: suspend () -> Unit = {}) {
        if (mutableAction.value.busy) return
        mutableAction.value = WorkoutExportSettingsAction(busy = true)
        viewModelScope.launch {
            var result = runAction(R.string.workout_auto_export_settings_failed, block)
            while (true) {
                val pick = pendingFolderPick ?: break
                pendingFolderPick = null
                val errorRes = if (pick.jobId == null) {
                    R.string.workout_auto_export_folder_required
                } else {
                    R.string.workout_auto_export_original_folder
                }
                result = runAction(errorRes) { exporter.selectFolder(pick.uri, pick.jobId) }
            }
            mutableAction.value = result
        }
    }

    private suspend fun runAction(errorRes: Int, block: suspend () -> Unit): WorkoutExportSettingsAction = try {
        block()
        WorkoutExportSettingsAction()
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        WorkoutExportSettingsAction(errorRes = errorRes)
    }

    private data class FolderPick(val uri: Uri, val jobId: String?)
}

internal data class WorkoutExportSettingsAction(val busy: Boolean = false, val errorRes: Int? = null)
