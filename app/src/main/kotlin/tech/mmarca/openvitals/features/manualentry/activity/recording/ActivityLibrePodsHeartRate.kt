package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.healthconnect.HealthConnectManager
import tech.mmarca.openvitals.healthconnect.LibrePodsHeartRateMaxAge

internal fun supportsLibrePodsHeartRate(exerciseType: Int?): Boolean =
    exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING

internal fun ActivityRecordingState.librePodsHeartRateSince(): Instant? =
    if (useLibrePodsHeartRate && supportsLibrePodsHeartRate(exerciseType) && status == ActivityRecordingStatus.RECORDING) {
        pauseIntervals.lastOrNull()?.endTime ?: startTime
    } else null

internal fun ActivityRecordingState.liveHeartRateBpm(now: Instant = Instant.now()): Long? =
    currentHeartRateBpm ?: liveLibrePodsHeartRateBpm(now)

internal fun ActivityRecordingState.liveLibrePodsHeartRateBpm(now: Instant): Long? =
    librePodsHeartRate?.sample?.takeIf {
        val since = librePodsHeartRateSince() ?: return@takeIf false
        !it.time.isBefore(since) && !it.time.isAfter(now) && now.isBefore(it.time.plus(LibrePodsHeartRateMaxAge))
    }?.beatsPerMinute

/** Display only: LibrePods already owns the Health Connect samples. Never feed the recorder's sample buffer. */
internal suspend fun ActivityRecordingController.observeLibrePodsHeartRate(healthConnect: HealthConnectManager) {
    val selectedRun = state.map { if (it.isActive && it.useLibrePodsHeartRate) it.startTime else null }
        .distinctUntilChanged()
    selectedRun.collectLatest { start ->
        if (start == null) return@collectLatest
        coroutineScope {
            var expiry: Job? = null
            while (isActive) {
                val current = state.value
                val since = current.librePodsHeartRateSince()
                val now = Instant.now()
                if (since != null && since <= now && current.currentHeartRateBpm == null) {
                    val read = healthConnect.readLibrePodsHeartRate(since, now)
                    val latest = state.value
                    if (latest.startTime == start && latest.librePodsHeartRateSince() == since) {
                        if (read?.error != null || latest.librePodsHeartRate?.error != null) {
                            expiry?.cancel()
                            showLibrePodsHeartRate(read?.takeIf { it.error != null })
                        }
                        val sample = read?.sample
                        if (sample != null && sample.time > (latest.librePodsHeartRate?.sample?.time ?: Instant.MIN)) {
                            val expiresAt = sample.time.plus(LibrePodsHeartRateMaxAge)
                            val remaining = Duration.between(Instant.now(), expiresAt).toMillis()
                            if (remaining > 0) {
                                expiry?.cancel()
                                showLibrePodsHeartRate(read)
                                expiry = launch {
                                    delay(remaining)
                                    showLibrePodsHeartRate(null)
                                }
                            }
                        }
                    }
                }
                delay(LibrePodsPollMillis)
            }
        }
    }
}

private const val LibrePodsPollMillis = 15_000L
