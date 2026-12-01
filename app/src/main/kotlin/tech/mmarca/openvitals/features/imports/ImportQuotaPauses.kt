package tech.mmarca.openvitals.features.imports

import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff

/**
 * How long each successive pause lasts once Health Connect refuses a write for
 * quota. Its quota refills continuously, so the first pauses are short; the
 * last value repeats until [IMPORT_QUOTA_PAUSE_BUDGET_MILLIS] is spent.
 */
val IMPORT_QUOTA_PAUSES_MILLIS: List<Long> = listOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L)

/** Pausing without a single accepted write for this long ends the run as rate limited. */
const val IMPORT_QUOTA_PAUSE_BUDGET_MILLIS = 30 * 60_000L

/** The pause counts down in slices this long, so Cancel is answered promptly. */
internal const val IMPORT_QUOTA_PAUSE_SLICE_MILLIS = 1_000L

/**
 * Runs [write], pausing and retrying while Health Connect refuses it for
 * quota. Null on success; the last error when the write was refused for
 * another reason, or still for quota once [pauses] would not wait again.
 * A cancellation of the calling coroutine is never swallowed here.
 */
internal suspend fun writeUntilAccepted(pauses: ImportQuotaPauses, write: suspend () -> Unit): Throwable? {
    while (true) {
        val error = runCatchingCancellable { write() }.exceptionOrNull()
        if (error == null) {
            pauses.writeAccepted()
            return null
        }
        if (!HealthConnectRateLimitBackoff.isRateLimitFailure(error)) return error
        if (!pauses.pause()) return error
    }
}

/**
 * The pauses one import run takes for quota, shared by the CSV and the Apple
 * Health imports. A pause counts down in slices so a cancel is seen within a
 * second; a streak of pauses without an accepted write is capped by
 * [IMPORT_QUOTA_PAUSE_BUDGET_MILLIS].
 */
internal class ImportQuotaPauses(
    private val isCancelled: () -> Boolean = { false },
    private val onCountdown: suspend (remainingSeconds: Int) -> Unit,
    private val waitMillis: suspend (Long) -> Unit,
) {
    private var streak = 0
    private var streakMillis = 0L
    private var count = 0
    private var waitMillisTotal = 0L

    fun writeAccepted() {
        streak = 0
        streakMillis = 0L
    }

    /** Waits out the next pause. False when the budget is spent or the run was cancelled. */
    suspend fun pause(): Boolean {
        if (streakMillis >= IMPORT_QUOTA_PAUSE_BUDGET_MILLIS) return false
        val pauseMillis = IMPORT_QUOTA_PAUSES_MILLIS[minOf(streak, IMPORT_QUOTA_PAUSES_MILLIS.lastIndex)]
        streak++
        streakMillis += pauseMillis
        count++
        var remaining = pauseMillis
        while (remaining > 0L) {
            if (isCancelled()) return false
            onCountdown(((remaining + 999L) / 1_000L).toInt())
            val slice = minOf(remaining, IMPORT_QUOTA_PAUSE_SLICE_MILLIS)
            waitMillis(slice)
            waitMillisTotal += slice
            remaining -= slice
        }
        return !isCancelled()
    }

    fun takeCount(): Int = count.also { count = 0 }

    fun takeWaitMillis(): Long = waitMillisTotal.also { waitMillisTotal = 0L }
}
