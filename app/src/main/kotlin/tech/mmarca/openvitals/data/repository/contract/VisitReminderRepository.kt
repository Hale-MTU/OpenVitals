package tech.mmarca.openvitals.data.repository.contract

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import tech.mmarca.openvitals.domain.medical.VisitReminder

/**
 * The reminders to book planned visits, and how often visits repeat. They live in Room: Health
 * Connect holds the visit and has no field for either.
 */
interface VisitReminderRepository {
    /** Emits after every change, whoever made it: the form, a deleted visit, a sync. */
    fun changes(): Flow<Unit>

    /** Every reminder, the removed ones included. */
    suspend fun all(): List<VisitReminder>

    /** The reminder and the repeat set for [visitId], or null when there are neither, or they were removed. */
    suspend fun find(visitId: String): VisitReminder?

    /** Sets or removes a reminder. One that says what is stored already is not written again. */
    suspend fun save(reminder: VisitReminder)

    /** Removes the reminder and the repeat of [visitId] when it has either. */
    suspend fun remove(visitId: String, now: Instant)

    /**
     * Takes another phone's [reminder] when it is the newer edit, and says whether it did. What
     * this phone showed stays its own, unless the reminder now comes on another day.
     */
    suspend fun merge(reminder: VisitReminder): Boolean

    suspend fun markNotified(visitIds: List<String>, at: Instant)
}
