package tech.mmarca.openvitals.features.medical.reminders

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.core.reminders.hasNotificationPermission
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.VisitReminderRepository
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medical.VisitReminderSchedule
import tech.mmarca.openvitals.domain.medical.string
import tech.mmarca.openvitals.domain.usecase.SaveManualMedicalRecordUseCase

/**
 * Shows the reminders to book planned visits and keeps one alarm armed for the next.
 * [VisitReminderSchedule] decides which are due; this class reads what is stored, shows those,
 * remembers that it did, and arms the alarm for the next morning one is due.
 *
 * It looks again when the alarm fires, after a restart, an update or a change of clock, each time
 * the app comes to the foreground, and after every change to a reminder, whoever made it: the
 * form, a deleted visit, a sync. Every path runs behind one mutex, so two looks never overlap.
 *
 * [plannedVisits] says which of the given visits are still there and still planned, or null when
 * that cannot be said. It reads medical records, so only the foreground path asks it.
 */
@Singleton
class VisitReminderController(
    private val repository: VisitReminderRepository,
    private val notifications: VisitReminderNotificationService,
    private val alarms: VisitReminderAlarmManager,
    dispatcherProvider: DispatcherProvider,
    private val canNotify: () -> Boolean,
    private val plannedVisits: suspend (List<String>) -> Set<String>?,
    private val clock: () -> ZonedDateTime = ZonedDateTime::now,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        repository: VisitReminderRepository,
        notifications: VisitReminderNotificationService,
        alarms: VisitReminderAlarmManager,
        dispatcherProvider: DispatcherProvider,
        medicalRecords: MedicalRecordsRepository,
        manualRecords: SaveManualMedicalRecordUseCase,
    ) : this(
        repository = repository,
        notifications = notifications,
        alarms = alarms,
        dispatcherProvider = dispatcherProvider,
        canNotify = { hasNotificationPermission(context) },
        plannedVisits = { ids -> plannedVisits(ids, medicalRecords, manualRecords) },
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcherProvider.io)
    private val looking = Mutex()

    init {
        scope.launch { repository.changes().collect { safely { look() } } }
    }

    fun handleAlarm(onComplete: () -> Unit = {}) = run(onComplete) { look() }

    /**
     * Arms the alarm again from what is stored. With [checkVisits], as when the app comes to the
     * foreground, a reminder whose visit is gone or no longer planned is removed first. A receiver
     * leaves it off: it does not hold a broadcast for a read of medical records.
     */
    fun restoreSchedule(checkVisits: Boolean = false, onComplete: () -> Unit = {}) = run(onComplete) {
        if (checkVisits) removeForChangedVisits()
        look()
    }

    private fun run(onComplete: () -> Unit, block: suspend () -> Unit) {
        scope.launch {
            try {
                safely(block)
            } finally {
                onComplete()
            }
        }
    }

    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            // The throwable says what went wrong. No visit is logged.
            Log.w(TAG, "A look at the visit reminders failed", failure)
        }
    }

    private suspend fun look() = looking.withLock {
        // Without the permission nothing is shown and nothing is marked: the reminder comes once it is granted.
        if (!canNotify()) {
            alarms.cancel()
            return@withLock
        }
        val now = clock()
        val reminders = repository.all()
        val shown = VisitReminderSchedule.due(reminders, now).mapNotNull { reminder ->
            runCatching { notifications.show(reminder.visitId) }
                .onFailure { if (it is CancellationException) throw it }
                .map { reminder.visitId }
                .getOrNull()
        }
        // Shown first, remembered second: if the process dies in between, the reminder comes twice, never not at all.
        repository.markNotified(shown, now.toInstant())
        val next = VisitReminderSchedule.nextAt(reminders, now)
        if (next == null) alarms.cancel() else alarms.schedule(next.toInstant().toEpochMilli())
    }

    private suspend fun removeForChangedVisits() {
        val now = clock()
        val pending = repository.all().filter { VisitReminderSchedule.isPending(it, now) }.map { it.visitId }
        if (pending.isEmpty()) return
        val planned = plannedVisits(pending) ?: return
        (pending - planned).forEach { visitId ->
            repository.remove(visitId, now.toInstant())
            notifications.cancel(visitId)
        }
    }

    private companion object {
        const val TAG = "VisitReminders"

        /**
         * Which of [ids] are visits in the manual source that are still planned. Null while there
         * is no manual source to look in or it cannot be read: a phone that has the reminder from a
         * sync and no access to medical records keeps it.
         */
        suspend fun plannedVisits(
            ids: List<String>,
            medicalRecords: MedicalRecordsRepository,
            manualRecords: SaveManualMedicalRecordUseCase,
        ): Set<String>? = try {
            val refs = ids.mapNotNull { manualRecords.refOf(ManualRecordKind.VISIT, it) }
            if (refs.size != ids.size) {
                null
            } else {
                medicalRecords.readRecords(refs)
                    .filter { record -> Json.parseToJsonElement(record.json).jsonObject.string("status") in ManualRecordKind.VISIT.futureStatuses }
                    .mapTo(mutableSetOf()) { it.ref.resourceId }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            Log.w(TAG, "Could not check the visits of the reminders", failure)
            null
        }
    }
}
