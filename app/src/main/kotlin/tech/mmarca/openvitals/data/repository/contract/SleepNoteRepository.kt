package tech.mmarca.openvitals.data.repository.contract

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import tech.mmarca.openvitals.domain.model.SleepNote

/**
 * The notes written on sleep sessions. They live in Room: Health Connect holds the sessions and
 * lets an app change only its own records. A note belongs to the session that covers its anchor;
 * see [SleepNote].
 */
interface SleepNoteRepository {
    /** Emits after every change, whoever made it: the form or a sync. */
    fun changes(): Flow<Unit>

    /** The notes filed from [start] up to [end], without the removed ones. */
    suspend fun notesBetween(start: Instant, end: Instant): List<SleepNote>

    /** Every note filed from [start] up to [end], the removed ones included: what a sync sends. */
    suspend fun allBetween(start: Instant, end: Instant): List<SleepNote>

    /** Saves [text] as the note of the session from [start] to [end]. A blank text removes it. */
    suspend fun save(start: Instant, end: Instant, text: String, now: Instant)

    /** Keeps the notes of the session from [start] to [end] with it when it moves to [newStart] to [newEnd]. */
    suspend fun move(start: Instant, end: Instant, newStart: Instant, newEnd: Instant, now: Instant)

    /** Takes another phone's [note] when it is the newer edit of its anchor, and says whether it did. */
    suspend fun merge(note: SleepNote): Boolean
}
