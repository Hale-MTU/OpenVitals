package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.annotation.StringRes
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecordingGoal.Interval

internal val ClassicTabata = Interval(20, 10, 8, finalRest = true)
internal val StarterTabata = ClassicTabata.copy(rounds = 4)
internal val DoubleTabata = ClassicTabata.copy(sets = 2, recovery = 60)

internal enum class IntervalPart(@param:StringRes val label: Int) {
    WARMUP(R.string.activity_recording_hrr_phase_warmup),
    WORK(R.string.recording_goal_hard),
    REST(R.string.recording_goal_easy),
    RECOVERY(R.string.interval_between_sets),
    COOLDOWN(R.string.interval_cooldown),
    DONE(R.string.recording_goal_done),
}

internal data class IntervalPhase(val part: IntervalPart, val round: Int, val remainingSeconds: Int, val set: Int = 1) {
    val done get() = part == IntervalPart.DONE
}

private val Interval.setSeconds get() = workSeconds * rounds + restSeconds * (rounds - 1)
private val Interval.lastRest get() = if (finalRest) restSeconds else 0
internal val Interval.totalSeconds get() = warmup + setSeconds * sets + recovery * (sets - 1) + lastRest + cooldown

/** Derive the phase from the recording clock, not the number of service ticks received. */
internal fun Interval.phaseAt(clockSeconds: Long): IntervalPhase {
    if (clockSeconds >= totalSeconds) return IntervalPhase(IntervalPart.DONE, rounds, 0, sets)
    val time = clockSeconds.coerceAtLeast(0).toInt()
    if (time < warmup) return IntervalPhase(IntervalPart.WARMUP, 1, warmup - time)
    val left = totalSeconds - time
    if (left <= cooldown) return IntervalPhase(IntervalPart.COOLDOWN, rounds, left, sets)
    if (left <= cooldown + lastRest) return IntervalPhase(IntervalPart.REST, rounds, left - cooldown, sets)

    // Between sets, recovery replaces the last round's rest.
    val setLength = setSeconds + recovery
    val set = (time - warmup) / setLength + 1
    val inSet = (time - warmup) % setLength
    if (inSet >= setSeconds) return IntervalPhase(IntervalPart.RECOVERY, rounds, setLength - inSet, set)
    val cycle = workSeconds + restSeconds
    val round = inSet / cycle + 1
    val at = inSet % cycle
    return if (at < workSeconds) IntervalPhase(IntervalPart.WORK, round, workSeconds - at, set)
    else IntervalPhase(IntervalPart.REST, round, cycle - at, set)
}

internal const val MaxIntervalSeconds = 1800
internal const val MaxIntervalRounds = 30
internal const val MaxIntervalSets = 10

// Keep the watch's three-field id for ordinary intervals. Never put a preset name in a recording.
internal val Interval.usesSimpleId: Boolean
    get() = sets == 1 && warmup == 0 && recovery == 0 && cooldown == 0 && !finalRest && vibrate && !speak && restSeconds > 0

internal fun Interval.intervalId(): String {
    val simple = "interval:$workSeconds:$restSeconds:$rounds"
    if (usesSimpleId) {
        return simple
    }
    val flags = (if (finalRest) 1 else 0) + (if (vibrate) 2 else 0) + (if (speak) 4 else 0)
    return "$simple:$sets:$warmup:$recovery:$cooldown:$flags"
}

internal fun intervalFromParts(parts: List<String>): Interval? {
    if (parts.size != 4 && parts.size != 9) return null
    val n = parts.drop(1).map { it.toIntOrNull() ?: return null }
    if (n[0] !in 1..MaxIntervalSeconds || n[1] !in 0..MaxIntervalSeconds || n[2] !in 1..MaxIntervalRounds) return null
    if (parts.size == 4) return if (n[1] > 0) Interval(n[0], n[1], n[2]) else null
    if (n[3] !in 1..MaxIntervalSets || (4..6).any { n[it] !in 0..MaxIntervalSeconds } || n[7] !in 0..7) return null
    return Interval(
        n[0], n[1], n[2], sets = n[3], warmup = n[4], recovery = n[5], cooldown = n[6],
        finalRest = n[7] and 1 != 0, vibrate = n[7] and 2 != 0, speak = n[7] and 4 != 0,
    )
}
