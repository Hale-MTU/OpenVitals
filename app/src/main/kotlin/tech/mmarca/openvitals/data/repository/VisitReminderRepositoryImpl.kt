package tech.mmarca.openvitals.data.repository

import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.performance.DefaultDispatcherProvider
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.data.local.medical.VisitReminderDao
import tech.mmarca.openvitals.data.local.medical.VisitReminderEntity
import tech.mmarca.openvitals.data.repository.contract.VisitReminderRepository
import tech.mmarca.openvitals.domain.medical.ReminderLeadUnit
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.VisitReminderLead
import tech.mmarca.openvitals.domain.medical.VisitRepeats

@Singleton
class VisitReminderRepositoryImpl @Inject constructor(
    private val dao: VisitReminderDao,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
) : VisitReminderRepository {

    override fun changes(): Flow<Unit> = dao.observe().drop(1).map { }

    override suspend fun all(): List<VisitReminder> = withContext(dispatchers.io) { dao.all().map { it.toReminder() } }

    override suspend fun find(visitId: String): VisitReminder? =
        withContext(dispatchers.io) { dao.byId(visitId)?.toReminder()?.takeIf { !it.isRemoved } }

    override suspend fun save(reminder: VisitReminder) = withContext(dispatchers.io) {
        val stored = dao.byId(reminder.visitId)?.toReminder()
        if (stored == null && reminder.isRemoved) return@withContext
        // Only what the form sets counts: the edit time and whether this phone showed it do not.
        if (stored != null && stored.copy(updatedAt = reminder.updatedAt, notifiedAt = reminder.notifiedAt) == reminder) return@withContext
        dao.upsert(reminder.toEntity())
    }

    override suspend fun remove(visitId: String, now: Instant) = save(VisitReminder.removed(visitId, now))

    override suspend fun merge(reminder: VisitReminder): Boolean = withContext(dispatchers.io) {
        val stored = dao.byId(reminder.visitId)?.toReminder()
        if (stored != null && !reminder.updatedAt.isAfter(stored.updatedAt)) return@withContext false
        dao.upsert(reminder.copy(notifiedAt = stored?.notifiedAt?.takeIf { stored.remindOn == reminder.remindOn }).toEntity())
        true
    }

    override suspend fun markNotified(visitIds: List<String>, at: Instant) = withContext(dispatchers.io) {
        if (visitIds.isNotEmpty()) dao.markNotified(visitIds, at.toEpochMilli())
    }
}

/** A lead or a repeat that cannot be read, as a later version might write, is none here. */
internal fun VisitReminderEntity.toReminder(): VisitReminder {
    val lead = ReminderLeadUnit.of(leadUnit)?.let { unit -> leadCount?.let { VisitReminderLead(it, unit) } }?.takeIf { it.isValid }
    return VisitReminder(
        visitId = visitId,
        lead = lead,
        remindOn = remindOnEpochDay?.takeIf { lead != null }?.let(LocalDate::ofEpochDay),
        updatedAt = Instant.ofEpochMilli(updatedAtMillis),
        notifiedAt = notifiedAtMillis?.let(Instant::ofEpochMilli),
        repeatMonths = repeatMonths?.takeIf(VisitRepeats::isValid),
    )
}

internal fun VisitReminder.toEntity(): VisitReminderEntity = VisitReminderEntity(
    visitId = visitId,
    leadCount = lead?.count.takeIf { hasReminder },
    leadUnit = lead?.unit?.code.takeIf { hasReminder },
    remindOnEpochDay = remindOn?.toEpochDay().takeIf { hasReminder },
    updatedAtMillis = updatedAt.toEpochMilli(),
    notifiedAtMillis = notifiedAt?.toEpochMilli(),
    repeatMonths = repeatMonths,
)
