package tech.mmarca.openvitals.data.repository.contract

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import tech.mmarca.openvitals.domain.model.SleepNote
import tech.mmarca.openvitals.domain.model.sleepNoteMove
import tech.mmarca.openvitals.domain.model.sleepNoteSave

/** In-memory sleep notes, with the rules of the real one: a save replaces the session's notes, a merge keeps the newer edit. */
class FakeSleepNoteRepository : SleepNoteRepository {
    val stored = sortedMapOf<Instant, SleepNote>()
    var failSaves = false
    private val changed = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

    override fun changes(): Flow<Unit> = changed

    override suspend fun notesBetween(start: Instant, end: Instant): List<SleepNote> =
        allBetween(start, end).filterNot { it.isRemoved }

    override suspend fun allBetween(start: Instant, end: Instant): List<SleepNote> =
        stored.values.filter { !it.anchor.isBefore(start) && it.anchor.isBefore(end) }

    override suspend fun save(start: Instant, end: Instant, text: String, now: Instant) {
        if (failSaves) error("disk full")
        val rows = sleepNoteSave(stored.values.toList(), start, end, text, now)
        if (rows.isEmpty()) return
        rows.forEach { stored[it.anchor] = it }
        changed.tryEmit(Unit)
    }

    override suspend fun move(start: Instant, end: Instant, newStart: Instant, newEnd: Instant, now: Instant) {
        if (failSaves) error("disk full")
        val rows = sleepNoteMove(stored.values.toList(), start, end, newStart, newEnd, now)
        if (rows.isEmpty()) return
        rows.forEach { stored[it.anchor] = it }
        changed.tryEmit(Unit)
    }

    override suspend fun merge(note: SleepNote): Boolean {
        val current = stored[note.anchor]
        if (current != null && !note.updatedAt.isAfter(current.updatedAt)) return false
        stored[note.anchor] = note
        changed.tryEmit(Unit)
        return true
    }
}
