package tech.mmarca.openvitals.core.performance

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay

@Singleton
class AppForegroundGate @Inject constructor() {

    private val foregroundState = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Observable [isForeground]. Garmin watches defer online errands until the companion is active. */
    val foregroundFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = foregroundState

    private var foreground: Boolean
        get() = foregroundState.value
        set(value) { foregroundState.value = value }

    val isForeground: Boolean
        get() = foregroundState.value

    /**
     * How many times the app has come to the foreground. A cache that must not
     * outlive a trip to another app (the Health Connect permission screen, say)
     * remembers the epoch it was filled in and is stale once this moves.
     */
    @Volatile
    var foregroundEpoch: Int = 0
        private set

    /**
     * Returns once [isForeground] knows whether the app was left before this call. The process
     * lifecycle reports a stop 700 ms late, in case another Activity starts: until then
     * [isForeground] is still true, while Health Connect already treats the app as in the background.
     */
    suspend fun awaitStopReport() = delay(StopReportMillis)

    fun registerProcessLifecycle(owner: LifecycleOwner) {
        owner.lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    foregroundEpoch += 1
                    foreground = true
                }

                override fun onStop(owner: LifecycleOwner) {
                    foreground = false
                }
            },
        )
    }

    private companion object {
        /** `ProcessLifecycleOwner`'s 700 ms, and some for the main thread to get to it. */
        const val StopReportMillis = 1_000L
    }
}
