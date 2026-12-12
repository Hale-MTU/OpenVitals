package tech.mmarca.openvitals.domain.model

import java.time.Instant
import tech.mmarca.healthcalculations.model.SleepData

/**
 * A note the user wrote on a sleep session: what might have shaped the night. Health Connect
 * lets an app change only the records it wrote, and most sleep comes from a watch's app, so the
 * note is kept in the app instead of in the session's own notes.
 *
 * It is filed under [anchor], the start of the session it was written on, and belongs to the
 * session the app shows over that instant. A record id would not hold: the segments of a night
 * are joined under a new id, and another phone gives each record its own. An empty [text] is a
 * removed note, kept so a sync does not bring it back.
 */
data class SleepNote(
    val anchor: Instant,
    val text: String,
    val updatedAt: Instant,
) {
    val isRemoved: Boolean get() = text.isBlank()

    companion object {
        /** The longest note the form takes. */
        const val MAX_LENGTH: Int = 1_000
    }
}

/** The notes filed at an instant the session from [start] to [end] covers, oldest first. */
fun List<SleepNote>.notesFor(start: Instant, end: Instant): List<SleepNote> =
    filter { !it.isRemoved && it.anchor.isCoveredBy(start, end) }.sortedBy { it.anchor }

/** The [session]'s notes as one text, oldest first with a blank line between; null when it has none. */
fun List<SleepNote>.noteTextFor(session: SleepData): String? = noteTextFor(session.startTime, session.endTime)

/** The notes of the session from [start] to [end] as one text; null when it has none. */
fun List<SleepNote>.noteTextFor(start: Instant, end: Instant): String? =
    notesFor(start, end).takeIf { it.isNotEmpty() }?.joinToString(NoteSeparator) { it.text }

/**
 * The rows to write when the user saves [text] on the session from [start] to [end], given the
 * [stored] notes. The form shows all the session's notes as one text, so the save replaces them
 * all: the first keeps its anchor and takes the text, and the others are removed. A first note
 * is filed at [start]. A blank text removes them all. Empty when the text is what is stored.
 */
fun sleepNoteSave(
    stored: List<SleepNote>,
    start: Instant,
    end: Instant,
    text: String,
    now: Instant,
): List<SleepNote> {
    val current = stored.notesFor(start, end)
    val trimmed = text.trim()
    if (trimmed == current.joinToString(NoteSeparator) { it.text }) return emptyList()
    val removed = current.map { it.copy(text = "", updatedAt = now) }
    if (trimmed.isEmpty()) return removed
    val anchor = current.firstOrNull()?.anchor ?: start
    return listOf(SleepNote(anchor, trimmed, now)) + removed.drop(1)
}

/** From [start] up to [end]; a session with no length covers its start alone. */
private fun Instant.isCoveredBy(start: Instant, end: Instant): Boolean =
    if (end.isAfter(start)) !isBefore(start) && isBefore(end) else this == start

private const val NoteSeparator = "\n\n"
