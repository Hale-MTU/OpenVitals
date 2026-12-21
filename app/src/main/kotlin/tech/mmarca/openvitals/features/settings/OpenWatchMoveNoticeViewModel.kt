package tech.mmarca.openvitals.features.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.data.repository.LegacyDeviceDataCleaner
import tech.mmarca.openvitals.data.repository.contract.OnboardingPreferences

/** What moved to OpenWatch, as the notice tells it. */
enum class OpenWatchMove {
    /** The watches and the scale (2.16). */
    DEVICES,

    /** The sensors of Settings → Sensors: straps, bike sensors, foot pods. */
    SENSORS,
}

/**
 * The one-time notice that devices moved to OpenWatch. The sensors' is due while the sensor list
 * kept before their move holds a sensor; the watches' and the scale's once on an install that was
 * onboarded before theirs (a fresh install marks it seen at onboarding). Dismissing it, by any
 * button or a tap outside, records the flag and cleans up what the removed device code left
 * behind, the sensor list with it, so neither comes back.
 */
@HiltViewModel
class OpenWatchMoveNoticeViewModel @Inject constructor(
    private val preferences: OnboardingPreferences,
    private val cleaner: LegacyDeviceDataCleaner,
) : ViewModel() {

    private val _notice = MutableStateFlow<OpenWatchMove?>(null)
    val notice: StateFlow<OpenWatchMove?> = _notice.asStateFlow()

    val visible: StateFlow<Boolean> = notice.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        if (preferences.onboardingDone) {
            viewModelScope.launch {
                _notice.value = when {
                    cleaner.hadSensors() -> OpenWatchMove.SENSORS
                    !preferences.openWatchMoveNoticeSeen -> OpenWatchMove.DEVICES
                    else -> null
                }
            }
        }
    }

    fun onDismissed() {
        if (_notice.value == null) return
        preferences.openWatchMoveNoticeSeen = true
        _notice.value = null
        viewModelScope.launch { cleaner.clean() }
    }
}
