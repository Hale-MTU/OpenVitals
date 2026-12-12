package tech.mmarca.openvitals.data.repository

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import tech.mmarca.openvitals.data.local.openOpenVitalsTestDatabase
import tech.mmarca.openvitals.domain.model.SleepNote

/** The sleep notes on a real SQLite: a save replaces the session's notes, and a merge keeps the newer edit. */
class SleepNoteRepositoryImplTest {

    private val db = openOpenVitalsTestDatabase()
    private val repository = SleepNoteRepositoryImpl(db.sleepNoteDao())

    private val bedtime = Instant.parse("2026-12-10T22:30:00Z")
    private val wake = Instant.parse("2026-12-11T06:45:00Z")
    private val written = Instant.parse("2026-12-11T08:00:00Z")

    @After
    fun tearDown() = db.close()

    @Test
    fun `a note is saved, edited and removed, and the removal stays as a mark`() = runTest {
        repository.save(bedtime, wake, "hot room", written)
        repository.save(bedtime, wake, "hot room, late coffee", written.plusSeconds(60))

        assertThat(repository.notesBetween(bedtime, wake))
            .containsExactly(SleepNote(bedtime, "hot room, late coffee", written.plusSeconds(60)))

        repository.save(bedtime, wake, "", written.plusSeconds(120))

        assertThat(repository.notesBetween(bedtime, wake)).isEmpty()
        assertThat(repository.allBetween(bedtime, wake)).containsExactly(SleepNote(bedtime, "", written.plusSeconds(120)))
    }

    @Test
    fun `a session with no length keeps its note`() = runTest {
        repository.save(bedtime, bedtime, "dozed off", written)

        assertThat(repository.notesBetween(bedtime, bedtime.plusMillis(1)).map { it.text }).containsExactly("dozed off")
    }

    @Test
    fun `a merge takes only a newer edit of the same anchor`() = runTest {
        repository.save(bedtime, wake, "mine", written)

        assertThat(repository.merge(SleepNote(bedtime, "older", written.minusSeconds(1)))).isFalse()
        assertThat(repository.merge(SleepNote(bedtime, "same time", written))).isFalse()
        assertThat(repository.merge(SleepNote(bedtime, "", written.plusSeconds(1)))).isTrue()

        assertThat(repository.allBetween(bedtime, wake)).containsExactly(SleepNote(bedtime, "", written.plusSeconds(1)))
    }
}
