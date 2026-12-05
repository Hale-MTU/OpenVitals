package tech.mmarca.openvitals.features.settings

import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.data.mirror.sync.MirrorStatus
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync
import tech.mmarca.openvitals.healthconnect.HealthConnectManager
import tech.mmarca.openvitals.healthconnect.HealthConnectSyncGate

data class HealthMirrorSettingsState(
    val status: MirrorStatus? = null,
    val paused: Boolean = false,
    /** Offered here and not given: the background read keeps the copy level, history makes it deep. */
    val missingBackgroundRead: Boolean = false,
    val missingHistoryRead: Boolean = false,
    val rebuilding: Boolean = false,
)

/** The local copy of Health Connect in Settings: how far it is, and the two grants that matter to it. */
@HiltViewModel
class HealthMirrorSettingsViewModel @Inject constructor(
    private val mirrorSync: MirrorSync,
    private val manager: HealthConnectManager,
    private val syncGate: HealthConnectSyncGate,
) : ViewModel() {

    private val _state = MutableStateFlow(HealthMirrorSettingsState())
    val state: StateFlow<HealthMirrorSettingsState> = _state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { mirrorSync.dataChanged.collect { refresh() } }
    }

    /** Called when Settings comes back to the front, after a grant screen say. */
    fun refresh() {
        viewModelScope.launch {
            val granted = runCatching { manager.grantedPermissions() }.getOrDefault(emptySet())
            val offered = manager.requestableAllPermissions
            fun missing(permission: String) = permission in offered && permission !in granted
            _state.value = _state.value.copy(
                status = runCatching { mirrorSync.status() }.getOrNull(),
                paused = !syncGate.isEnabled,
                missingBackgroundRead = missing(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND),
                missingHistoryRead = missing(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY),
            )
        }
    }

    fun discardRefused() {
        viewModelScope.launch {
            runCatching { mirrorSync.discardRefused() }
            refresh()
        }
    }

    fun rebuild() {
        if (_state.value.rebuilding) return
        _state.value = _state.value.copy(rebuilding = true)
        viewModelScope.launch {
            runCatching { mirrorSync.rebuild() }
            _state.value = _state.value.copy(rebuilding = false)
            refresh()
        }
    }
}
