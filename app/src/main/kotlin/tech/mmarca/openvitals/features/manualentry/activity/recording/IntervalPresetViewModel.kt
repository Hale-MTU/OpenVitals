package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.data.repository.IntervalPresetStore
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecordingGoal.Interval

@HiltViewModel
internal class IntervalPresetViewModel @Inject constructor(
    private val store: IntervalPresetStore,
    dispatchers: DispatcherProvider,
) : ViewModel() {
    private val timers = MutableStateFlow<Map<String, Interval>?>(null)
    val presets = timers.asStateFlow()

    init {
        viewModelScope.launch {
            timers.value = withContext(dispatchers.io) {
                store.read().mapNotNull { (name, id) ->
                    (RecordingGoal.fromId(id) as? Interval)?.let { name to it }
                }.toMap().toSortedMap()
            }
        }
    }

    fun save(previous: String?, name: String, timer: Interval) {
        val saved = timers.value ?: return
        if (!canSavePreset(saved.keys, previous, name)) return
        val updated = saved.toMutableMap()
        if (previous != null) updated.remove(previous)
        updated[name.trim()] = timer
        persist(updated)
    }

    fun delete(name: String) {
        val saved = timers.value ?: return
        persist(saved - name)
    }

    private fun persist(updated: Map<String, Interval>) {
        store.write(updated.mapValues { it.value.id })
        timers.value = updated.toSortedMap()
    }
}

internal fun canSavePreset(names: Set<String>, previous: String?, name: String): Boolean {
    val key = name.trim()
    return key.isNotEmpty() && key.length <= IntervalPresetStore.MaxNameLength && key.none { it.isISOControl() } &&
        names.none { it != previous && it.equals(key, ignoreCase = true) }
}
