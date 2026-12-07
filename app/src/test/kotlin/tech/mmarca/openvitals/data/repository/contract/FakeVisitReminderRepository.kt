package tech.mmarca.openvitals.data.repository.contract

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import tech.mmarca.openvitals.domain.medical.VisitReminder

/** In-memory visit reminders, with the rules of the real one: an unchanged save writes nothing, a merge keeps the newer edit. */
class FakeVisitReminderRepository : VisitReminderRepository {
    val stored = linkedMapOf<String, VisitReminder>()
    private val changed = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

    override fun changes(): Flow<Unit> = changed

    override suspend fun all(): List<VisitReminder> = stored.values.toList()

    override suspend fun find(visitId: String): VisitReminder? = stored[visitId]?.takeIf { !it.isRemoved }

    override suspend fun save(reminder: VisitReminder) {
        val current = stored[reminder.visitId]
        if (current == null && reminder.isRemoved) return
        if (current != null && current.copy(updatedAt = reminder.updatedAt, notifiedAt = reminder.notifiedAt) == reminder) return
        stored[reminder.visitId] = reminder
        changed.tryEmit(Unit)
    }

    override suspend fun remove(visitId: String, now: Instant) = save(VisitReminder.removed(visitId, now))

    override suspend fun merge(reminder: VisitReminder): Boolean {
        val current = stored[reminder.visitId]
        if (current != null && !reminder.updatedAt.isAfter(current.updatedAt)) return false
        stored[reminder.visitId] = reminder.copy(notifiedAt = current?.notifiedAt?.takeIf { current.remindOn == reminder.remindOn })
        changed.tryEmit(Unit)
        return true
    }

    override suspend fun markNotified(visitIds: List<String>, at: Instant) {
        visitIds.forEach { id -> stored[id]?.let { stored[id] = it.copy(notifiedAt = at) } }
    }
}
