package tech.mmarca.openvitals.domain.model

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import org.junit.Test
import tech.mmarca.healthcalculations.model.SleepData

/** Which session a note belongs to, and what a save writes. */
class SleepNoteTest {

    private val bedtime = Instant.parse("2026-12-10T22:30:00Z")
    private val wake = Instant.parse("2026-12-11T06:45:00Z")
    private val written = Instant.parse("2026-12-11T08:00:00Z")
    private val edited = written.plusSeconds(600)

    private fun note(anchor: Instant, text: String, at: Instant = written) = SleepNote(anchor, text, at)

    @Test
    fun `a note belongs to the session that covers its anchor, start included and end not`() {
        val atStart = note(bedtime, "coffee at six")
        val atWake = note(wake, "the next night")
        val removed = note(bedtime.plusSeconds(60), "")

        assertThat(listOf(atStart, atWake, removed).notesFor(bedtime, wake)).containsExactly(atStart)
    }

    @Test
    fun `a night joined from two segments shows both notes, oldest first`() {
        val secondSegment = bedtime.plusSeconds(4 * 3600)
        val notes = listOf(note(secondSegment, "woke at three"), note(bedtime, "late dinner"))
        val night = SleepData(id = "merged", startTime = bedtime, endTime = wake, durationMs = 0, source = "watch")

        assertThat(notes.noteTextFor(night)).isEqualTo("late dinner\n\nwoke at three")
        assertThat(emptyList<SleepNote>().noteTextFor(night)).isNull()
    }

    @Test
    fun `a session with no length covers its start alone`() {
        val notes = listOf(note(bedtime, "nap"), note(bedtime.plusMillis(1), "other"))

        assertThat(notes.noteTextFor(bedtime, bedtime)).isEqualTo("nap")
    }

    @Test
    fun `a first note is filed at the session's start, trimmed`() {
        assertThat(sleepNoteSave(emptyList(), bedtime, wake, "  hot room \n", written))
            .containsExactly(note(bedtime, "hot room"))
    }

    @Test
    fun `an edit keeps the note's anchor, even when the session now starts earlier`() {
        val stored = listOf(note(bedtime, "hot room"))
        val earlierStart = bedtime.minusSeconds(1800)

        assertThat(sleepNoteSave(stored, earlierStart, wake, "hot room, late coffee", edited))
            .containsExactly(note(bedtime, "hot room, late coffee", edited))
    }

    @Test
    fun `saving over two notes keeps one text at the first anchor and removes the other`() {
        val second = bedtime.plusSeconds(4 * 3600)
        val stored = listOf(note(bedtime, "late dinner"), note(second, "woke at three"))

        assertThat(sleepNoteSave(stored, bedtime, wake, "late dinner, woke at three", edited))
            .containsExactly(note(bedtime, "late dinner, woke at three", edited), note(second, "", edited))
            .inOrder()
    }

    @Test
    fun `a note the moved session no longer covers goes to its new start`() {
        val laterStart = bedtime.plusSeconds(1800)
        val stored = listOf(note(bedtime, "late dinner"))

        assertThat(sleepNoteMove(stored, bedtime, wake, laterStart, wake, edited))
            .containsExactly(note(laterStart, "late dinner", edited), note(bedtime, "", edited))
            .inOrder()
    }

    @Test
    fun `a moved note joins the one already at the new start, and leaves the rest alone`() {
        val laterStart = bedtime.plusSeconds(1800)
        val stored = listOf(note(bedtime, "late dinner"), note(laterStart, "hot room"), note(wake.minusSeconds(60), "alarm"))

        assertThat(sleepNoteMove(stored, bedtime, wake, laterStart, wake, edited))
            .containsExactly(note(laterStart, "late dinner\n\nhot room", edited), note(bedtime, "", edited))
    }

    @Test
    fun `a session that still covers its notes writes none`() {
        val stored = listOf(note(bedtime, "late dinner"))

        assertThat(sleepNoteMove(stored, bedtime, wake, bedtime.minusSeconds(600), wake, edited)).isEmpty()
        assertThat(sleepNoteMove(emptyList(), bedtime, wake, wake, wake.plusSeconds(60), edited)).isEmpty()
    }

    @Test
    fun `a blank text removes the notes, and an unchanged text writes nothing`() {
        val stored = listOf(note(bedtime, "hot room"))

        assertThat(sleepNoteSave(stored, bedtime, wake, "   ", edited)).containsExactly(note(bedtime, "", edited))
        assertThat(sleepNoteSave(stored, bedtime, wake, "hot room ", edited)).isEmpty()
        assertThat(sleepNoteSave(listOf(note(bedtime, "")), bedtime, wake, "", edited)).isEmpty()
    }
}
