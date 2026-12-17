package tech.mmarca.openvitals.features.medications.reminders

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.core.reminders.hasNotificationPermission
import tech.mmarca.openvitals.data.repository.contract.MedicationPreferences
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.data.repository.contract.suppliesLeft
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseSlot
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.MedicationReminderPlanner
import tech.mmarca.openvitals.domain.medication.ReminderSettings
import tech.mmarca.openvitals.domain.medication.occurrences
import tech.mmarca.openvitals.features.medications.MedicationDoseNutrition
import tech.mmarca.openvitals.features.medications.NoMedicationDoseNutrition

/**
 * Keeps the medication reminders going. It decides nothing: [MedicationReminderPlanner] does,
 * from the schedules, the dose log and what this phone has already done. This class gathers
 * those, shows what the planner says to show, saves what it says to remember, and arms the alarm
 * for when it says to look again.
 *
 * It looks again when the alarm fires, after a restart, an update or a change of clock, each time
 * the app comes to the foreground, and after every change to a medication or a dose, whoever
 * made it. Every path runs behind one mutex, so two looks never overlap.
 */
@Singleton
class MedicationReminderController(
    private val repository: MedicationRepository,
    private val preferences: MedicationPreferences,
    private val notifications: MedicationReminderNotificationService,
    private val alarms: MedicationReminderAlarmManager,
    dispatcherProvider: DispatcherProvider,
    private val canNotify: () -> Boolean,
    private val clock: () -> ZonedDateTime = ZonedDateTime::now,
    private val doseNutrition: MedicationDoseNutrition = NoMedicationDoseNutrition,
) : MedicationReminderSettings {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        repository: MedicationRepository,
        preferences: MedicationPreferences,
        notifications: MedicationReminderNotificationService,
        alarms: MedicationReminderAlarmManager,
        dispatcherProvider: DispatcherProvider,
        doseNutrition: MedicationDoseNutrition,
    ) : this(
        repository,
        preferences,
        notifications,
        alarms,
        dispatcherProvider,
        canNotify = { hasNotificationPermission(context) },
        doseNutrition = doseNutrition,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcherProvider.io)
    private val looking = Mutex()

    init {
        // A dose logged on the screen, an edit of a schedule, a sync from another phone: none of them
        // has to remember to tell the reminders.
        scope.launch { repository.changes().collect { safely { look() } } }
    }

    override fun enabled(): Boolean = preferences.remindersEnabled

    override fun followUp(): Boolean = preferences.followUpEnabled

    override fun setEnabled(enabled: Boolean) {
        preferences.remindersEnabled = enabled
        // Each time they are turned on the watch starts afresh: what came due while they were off is not theirs.
        preferences.remindersSince = if (enabled) clock().toInstant() else null
        applyStored()
    }

    override fun setFollowUp(enabled: Boolean) {
        preferences.followUpEnabled = enabled
        applyStored()
    }

    override fun mutedMedications(): Set<String> = preferences.remindersOff

    override fun setMedicationReminders(medicationId: String, on: Boolean) {
        val off = preferences.remindersOff
        if (on == (medicationId !in off)) return
        preferences.remindersOff = if (on) off - medicationId else off + medicationId
        // Back on, the doses that came due while they were off are not theirs, as when all reminders are turned on.
        if (on) preferences.remindersBackOn = preferences.remindersBackOn + (medicationId to clock().toInstant())
        applyStored()
    }

    override fun applyStored() = run({}) { look() }

    override suspend fun lateOrMissedLastWeek(): Int {
        val since = preferences.remindersSince ?: return 0
        val weekAgo = clock().toInstant().minus(MedicationReminderPlanner.Lookback)
        return MedicationReminderPlanner.lateOrMissed(repository.reminderStates(maxOf(since, weekAgo)))
    }

    fun handleAlarm(onComplete: () -> Unit = {}) = run(onComplete) { look() }

    /** [repost] puts back, quietly, the prompts a restart or an update took off the screen. */
    fun restoreSchedule(repost: Boolean = false, onComplete: () -> Unit = {}) = run(onComplete) {
        look(repost)
        if (preferences.remindersEnabled) repository.pruneReminderStates(clock().toInstant().minus(KeepStatesFor))
    }

    /**
     * A button on a reminder. Taken and Skip write only where nothing stands for the dose, so a
     * tap on a reminder still on screen cannot overwrite what the user has since said in the app.
     */
    fun handleAction(action: MedicationReminderAction, slotKey: String, medicationIds: List<String>, onComplete: () -> Unit = {}) = run(onComplete) {
        val now = clock()
        when (action) {
            MedicationReminderAction.SNOOZE -> {
                val shown = repository.reminderStates(now.toInstant().minus(KeepStatesFor))
                    .filter { it.slot == slotKey && it.medicationId in medicationIds }
                repository.saveReminderStates(MedicationReminderPlanner.snoozed(shown, now.toInstant()))
            }
            MedicationReminderAction.TAKEN, MedicationReminderAction.SKIPPED -> {
                val slot = DoseSlot.parse(slotKey) ?: return@run
                val taken = action == MedicationReminderAction.TAKEN
                medicationIds.forEach { id ->
                    val quantity = repository.plan(id)?.occurrences(slot.date, slot.date)?.firstOrNull { it.slot == slot }?.quantity
                    val dose = DoseLog(
                        medicationId = id,
                        slot = slotKey,
                        date = slot.date,
                        status = if (taken) DoseStatus.TAKEN else DoseStatus.SKIPPED,
                        updatedAt = now.toInstant(),
                        quantity = quantity.takeIf { taken },
                        takenAt = now.toInstant().takeIf { taken },
                        zoneOffsetSeconds = now.offset.totalSeconds.takeIf { taken },
                    )
                    // A skip writes only where nothing was taken, so it has no record to remove.
                    if (repository.logIfUnlogged(dose) && taken) doseNutrition.logged(dose)
                }
            }
        }
        look()
    }

    private fun run(onComplete: () -> Unit, work: suspend () -> Unit) {
        scope.launch {
            try {
                safely(work)
            } finally {
                onComplete()
            }
        }
    }

    /** A look that fails must not take the app down, nor stop the looks that come after it. */
    private suspend fun safely(work: suspend () -> Unit) {
        try {
            work()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            // The throwable says what went wrong. No dose and no name is logged.
            Log.w(TAG, "A look at the medication reminders failed", failure)
        }
    }

    private suspend fun look(repost: Boolean = false) = looking.withLock {
        if (!preferences.remindersEnabled || !canNotify()) {
            alarms.cancel()
            notifications.cancelAllExcept(emptySet())
            return@withLock
        }
        val now = clock()
        val instant = now.toInstant()
        val since = preferences.remindersSince ?: instant.also { preferences.remindersSince = it }
        val plans = repository.plans()
        val plan = MedicationReminderPlanner.plan(
            plans = plans,
            logs = repository.doses(now.toLocalDate().minusDays(LookbackDays + 1), now.toLocalDate().plusDays(1)),
            states = repository.reminderStates(instant.minus(KeepStatesFor)),
            now = instant,
            zone = now.zone,
            watchingSince = since,
            settings = ReminderSettings(followUp = preferences.followUpEnabled),
            supplies = repository.suppliesLeft(plans),
            muted = preferences.remindersOff,
            backOnSince = preferences.remindersBackOn,
        )
        val shown = runCatching { notifications.shownSlots() }.getOrDefault(emptyMap())
        val unposted = mutableSetOf<String>()
        plan.prompts.forEach { prompt ->
            runCatching {
                when {
                    prompt.alert -> notifications.show(prompt, alert = true, now = instant)
                    // On screen as it should be: left alone. A dose's two alarms often fire together, and
                    // posting it again, quietly, would take away the pop-up the first one just raised.
                    shown[prompt.slot.key] == prompt.contentKey -> Unit
                    // One the user swiped away is not brought back by a look they did not ask for.
                    repost || prompt.slot.key in shown -> notifications.show(prompt, alert = false, now = instant)
                }
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                if (prompt.alert) unposted += prompt.slot.key
            }
        }
        if (unposted.isNotEmpty()) Log.w(TAG, "Could not post ${unposted.size} medication reminder(s)")
        runCatching { notifications.cancelAllExcept(plan.prompts.mapTo(mutableSetOf()) { it.slot.key }) }
        // The alarm first: whatever fails after this, the reminders look again. A prompt that could not
        // be posted is tried again soon, since nothing remembers it as announced.
        val retry = instant.plus(RetryPostAfter).takeIf { unposted.isNotEmpty() }
        val next = listOfNotNull(plan.nextEventAt, retry).minOrNull()
        if (next == null) alarms.cancel() else alarms.schedule(next.toEpochMilli(), instant.toEpochMilli())
        // Shown first, remembered second: if the process dies in between, the dose is announced twice, never not at all.
        repository.saveReminderStates(plan.writes.filterNot { it.slot in unposted })
    }

    private companion object {
        const val TAG = "MedicationReminders"
        val LookbackDays: Long = MedicationReminderPlanner.Lookback.toDays()

        /** How soon a reminder that could not be posted is tried again. */
        val RetryPostAfter: Duration = Duration.ofMinutes(15)

        /** Longer than the planner looks back, so a state it still needs is never forgotten. */
        val KeepStatesFor: Duration = MedicationReminderPlanner.Lookback.plusDays(3)
    }
}
