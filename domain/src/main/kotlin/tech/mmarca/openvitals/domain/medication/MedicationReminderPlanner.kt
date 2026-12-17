package tech.mmarca.openvitals.domain.medication

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * What this phone did about one dose's reminder. [notifiedAt] is null for a dose that came due
 * and was never announced: the phone was off, or the alarm came too late to be worth showing.
 * [followUpAt] is the last time it was announced again. While [snoozedUntil] is set it is hidden.
 */
data class ReminderSlotState(
    val medicationId: String,
    val slot: String,
    val dueAt: Instant,
    val notifiedAt: Instant? = null,
    val followUpAt: Instant? = null,
    val snoozedUntil: Instant? = null,
)

/**
 * How reminders behave. A dose not logged is announced once more [followUpAfter] the first time,
 * when [followUp] is on. An alarm that fires more than [maxLate] after a dose came due does not
 * announce it; a prompt stays up at least [graceAfterAlert] after it last made a sound.
 */
data class ReminderSettings(
    val followUp: Boolean = true,
    val followUpAfter: Duration = Duration.ofMinutes(30),
    val maxLate: Duration = Duration.ofHours(4),
    val graceAfterAlert: Duration = Duration.ofMinutes(30),
    val snoozeFor: Duration = Duration.ofMinutes(10),
)

/** One medication in a prompt. [supply] is what is left of it at home, where that is counted. */
data class ReminderDose(val medicationId: String, val name: String, val quantity: Double, val supply: SupplyLeft? = null)

/**
 * A notification that should be on screen: the doses due at [slot] that nothing was said of.
 * [alert] is true when it should make itself heard now, false when it only has to stay as it is.
 * After [visibleUntil] it is no longer worth showing.
 */
data class ReminderPrompt(val slot: DoseSlot, val doses: List<ReminderDose>, val alert: Boolean, val visibleUntil: Instant) {
    /** The same for two prompts that read the same, so one already on screen is told from one that has changed. */
    val contentKey: Int get() = doses.hashCode()
}

/**
 * What to do now. [prompts] is every notification that may be on screen; any other is stale.
 * [writes] are the states that changed. [nextEventAt] is when to look again, or null when
 * nothing is ever due.
 */
data class ReminderPlan(val prompts: List<ReminderPrompt>, val writes: List<ReminderSlotState>, val nextEventAt: Instant?)

/**
 * Decides what the reminders should do at [now], from the schedules, the dose log and what this
 * phone has already done. It holds no state and reads no clock, so every rule here is tested.
 *
 * - A dose is announced once when it comes due, once more as a follow-up, and once when a snooze ends.
 * - A follow-up or the end of a snooze that comes too late to be worth it makes no sound.
 * - Only the latest due dose of a medication can have a prompt: an earlier one gives way to it,
 *   so a medication never has two prompts at once.
 * - A dose is known by its slot, a local day and time. A change of time zone or of the clock moves
 *   the instant it is due, not its identity, so a dose announced once is never announced as new.
 * - An alarm that fires late handles every dose that came due since: the latest is announced if it
 *   is not too old, and the others are recorded as never announced.
 * - Nothing is said of a dose that came due before reminders were watching: it was never theirs to
 *   announce, so it is neither prompted nor counted as missed.
 * - A medication whose reminders are off on this phone has nothing said of it. Turned back on, its
 *   reminders watch from then, as if they had just been turned on.
 */
object MedicationReminderPlanner {
    /** How far back a late alarm looks for doses that came due. Also how long a state is worth keeping. */
    val Lookback: Duration = Duration.ofDays(7)

    fun plan(
        plans: List<MedicationPlan>,
        logs: List<DoseLog>,
        states: List<ReminderSlotState>,
        now: Instant,
        zone: ZoneId,
        /** When reminders were turned on. A dose due before it is left alone. */
        watchingSince: Instant,
        settings: ReminderSettings = ReminderSettings(),
        /** What is left of each medication whose supply is counted. Said in its prompt; it decides nothing. */
        supplies: Map<String, SupplyLeft> = emptyMap(),
        /** The medications whose reminders are off on this phone. */
        muted: Set<String> = emptySet(),
        /** When a medication's reminders were last turned back on, for those that ever were. */
        backOnSince: Map<String, Instant> = emptyMap(),
    ): ReminderPlan {
        val nowLocal = LocalDateTime.ofInstant(now, zone)
        val said = logs.filter { it.status != DoseStatus.CLEARED }.map { it.medicationId to it.slot }.toSet()
        val known = states.associateBy { it.medicationId to it.slot }
        val writes = mutableListOf<ReminderSlotState>()
        val shown = mutableListOf<Shown>()
        val wakeAt = mutableListOf<Instant>()

        plans.filterNot { it.medication.isDeleted || it.medication.isArchived || it.medication.id in muted }.forEach { plan ->
            val id = plan.medication.id
            val since = backOnSince[id]?.let { maxOf(it, watchingSince) } ?: watchingSince
            val today = nowLocal.toLocalDate()
            // Around a clock change a slot's place on the clock and the instant it is due disagree, so
            // what is due and what is next are both told by the instant.
            val around = plan.occurrences(nowLocal.minus(Lookback).toLocalDate(), today.plusDays(1))
            val upcoming = around.firstOrNull { it.slot.dueAt(zone).isAfter(now) } ?: plan.nextOccurrenceAfter(today.plusDays(1).atTime(LocalTime.MAX))
            upcoming?.let { wakeAt += it.slot.dueAt(zone) }
            val due = around.filter { occurrence ->
                val dueAt = occurrence.slot.dueAt(zone)
                !dueAt.isAfter(now) && !dueAt.isBefore(since)
            }
            // An earlier dose gives way to the latest. One never announced is recorded as such.
            due.dropLast(1).forEach { missed ->
                val key = id to missed.slot.key
                if (key !in said && key !in known) writes += ReminderSlotState(id, missed.slot.key, missed.slot.dueAt(zone))
            }
            val latest = due.lastOrNull() ?: return@forEach
            if (id to latest.slot.key in said) return@forEach
            val dueAt = latest.slot.dueAt(zone)
            val next = plan.nextOccurrenceAfter(latest.slot.at)?.slot?.dueAt(zone)
            val window = next?.let { minOf(settings.maxLate, Duration.between(dueAt, it).dividedBy(2)) } ?: settings.maxLate
            val outcome = decide(known[id to latest.slot.key], id, latest.slot.key, dueAt, dueAt.plus(window), now, settings)
            outcome.write?.let { writes += it }
            outcome.wakeAt?.let { wakeAt += it }
            outcome.visibleUntil?.let { until ->
                shown += Shown(latest.slot, ReminderDose(id, plan.medication.displayName, latest.quantity, supplies[id]), outcome.alert, until)
            }
        }

        val prompts = shown.groupBy { it.slot }.toSortedMap().map { (slot, rows) ->
            ReminderPrompt(
                slot = slot,
                doses = rows.map { it.dose }.sortedBy { it.name.lowercase() },
                alert = rows.any { it.alert },
                visibleUntil = rows.maxOf { it.visibleUntil },
            )
        }
        return ReminderPlan(prompts, writes, wakeAt.filter { it.isAfter(now) }.minOrNull())
    }

    /** [states] hidden until [now] plus the snooze. A state that was never announced is left out: it has no prompt to hide. */
    fun snoozed(states: List<ReminderSlotState>, now: Instant, settings: ReminderSettings = ReminderSettings()): List<ReminderSlotState> =
        states.filter { it.notifiedAt != null }.map { it.copy(snoozedUntil = now.plus(settings.snoozeFor)) }

    /**
     * How many doses in [states] were announced more than [lateAfter] after they came due, or not
     * at all. It is what the app can tell the user about how this phone delivers reminders.
     */
    fun lateOrMissed(states: List<ReminderSlotState>, lateAfter: Duration = Duration.ofMinutes(15)): Int =
        states.count { state -> state.notifiedAt?.let { Duration.between(state.dueAt, it) > lateAfter } ?: true }

    private class Shown(val slot: DoseSlot, val dose: ReminderDose, val alert: Boolean, val visibleUntil: Instant)

    /** [visibleUntil] is null for a dose with no prompt: hidden by a snooze, or no longer worth showing. */
    private class Outcome(val write: ReminderSlotState? = null, val alert: Boolean = false, val visibleUntil: Instant? = null, val wakeAt: Instant? = null)

    private fun decide(
        state: ReminderSlotState?,
        medicationId: String,
        slot: String,
        dueAt: Instant,
        worthUntil: Instant,
        now: Instant,
        settings: ReminderSettings,
    ): Outcome {
        if (state == null) {
            val fresh = ReminderSlotState(medicationId, slot, dueAt)
            // Too late to be worth a prompt: it is recorded, and the screen shows the dose as not logged.
            if (!now.isBefore(worthUntil)) return Outcome(write = fresh)
            val until = maxOf(worthUntil, now.plus(settings.graceAfterAlert))
            return Outcome(fresh.copy(notifiedAt = now), alert = true, visibleUntil = until, wakeAt = now.plus(settings.followUpAfter).takeIf { settings.followUp })
        }
        // An alert that was to come at [at] and was held back, by a phone switched off say, keeps to the same
        // limit as the first one: yesterday's dose makes no sound today. One due near the limit has its half hour.
        fun tooLateFor(at: Instant): Boolean = !now.isBefore(maxOf(worthUntil, at.plus(settings.graceAfterAlert)))
        // A clock set back must not push a follow-up into the far future, nor keep a prompt up for ever.
        val notifiedAt = minOf(state.notifiedAt ?: return Outcome(), now)
        state.snoozedUntil?.let { until ->
            if (now.isBefore(until)) return Outcome(wakeAt = until)
            if (tooLateFor(until)) return Outcome()
            return Outcome(state.copy(snoozedUntil = null, followUpAt = now), alert = true, visibleUntil = now.plus(settings.graceAfterAlert))
        }
        val followUpAt = notifiedAt.plus(settings.followUpAfter)
        if (settings.followUp && state.followUpAt == null && !now.isBefore(followUpAt) && !tooLateFor(followUpAt)) {
            return Outcome(state.copy(followUpAt = now), alert = true, visibleUntil = maxOf(worthUntil, now.plus(settings.graceAfterAlert)))
        }
        val lastAlert = maxOf(notifiedAt, minOf(state.followUpAt ?: notifiedAt, now))
        val until = maxOf(worthUntil, lastAlert.plus(settings.graceAfterAlert))
        if (!now.isBefore(until)) return Outcome()
        return Outcome(visibleUntil = until, wakeAt = followUpAt.takeIf { settings.followUp && state.followUpAt == null })
    }
}
