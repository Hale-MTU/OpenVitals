package tech.mmarca.openvitals.features.devicesync.store

import android.util.Log
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.Instant
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.FakeSleepNoteRepository
import tech.mmarca.openvitals.domain.model.SleepNote
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem

/** Sleep notes between two phones: the newer edit wins, a removal travels, and only the chosen range moves. */
class SleepNoteSyncStoreTest {

    private val phoneA = FakeSleepNoteRepository()
    private val phoneB = FakeSleepNoteRepository()
    private val windowStart = Instant.parse("2026-11-01T00:00:00Z")
    private val windowEnd = Instant.parse("2026-12-12T00:00:00Z")
    private val bedtime = Instant.parse("2026-12-10T22:30:00Z")
    private val written = Instant.parse("2026-12-11T08:00:00Z")
    private val later = written.plusSeconds(3600)
    private val note = SleepNote(bedtime, "late coffee", written)

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    private fun store(repository: FakeSleepNoteRepository) = SleepNoteSyncStore(repository, windowStart, windowEnd)

    private suspend fun send(from: FakeSleepNoteRepository, to: FakeSleepNoteRepository): Set<String> {
        val items = store(from).readItemChunks(SleepNoteSyncTypes.all.toSet(), 50).toList().flatten()
        return store(to).writeItems(items.filter(store(to)::accepts))
    }

    @Test
    fun `a note arrives on the same night, and the next sync finds it already there`() = runTest {
        phoneA.stored[bedtime] = note

        val written = send(phoneA, phoneB)

        assertThat(written).containsExactly(sleepNoteKey(note))
        assertThat(phoneB.stored[bedtime]).isEqualTo(note)
        assertThat(store(phoneB).readKeys(SleepNoteSyncTypes.all.toSet()).toList()).containsExactly(sleepNoteKey(note))
    }

    @Test
    fun `the newer edit wins in either direction, and a removal is an edit`() = runTest {
        phoneA.stored[bedtime] = note
        phoneB.stored[bedtime] = SleepNote(bedtime, "", later)

        assertThat(send(phoneA, phoneB)).isEmpty()
        assertThat(phoneB.stored[bedtime]?.isRemoved).isTrue()

        send(phoneB, phoneA)
        assertThat(phoneA.stored[bedtime]).isEqualTo(SleepNote(bedtime, "", later))
    }

    @Test
    fun `a note outside the chosen range is neither sent nor kept`() = runTest {
        val old = SleepNote(windowStart.minusSeconds(3600), "last year", written)
        phoneA.stored[old.anchor] = old

        assertThat(store(phoneA).readKeys(SleepNoteSyncTypes.all.toSet()).toList()).isEmpty()
        val item = SyncItem(sleepNoteKey(old), SleepNoteSyncTypes.NOTE, encodeSleepNote(old))
        assertThat(store(phoneB).accepts(item)).isFalse()
    }

    @Test
    fun `what this build cannot read is skipped, never taken for a removal`() = runTest {
        phoneB.stored[bedtime] = note
        val anchor = bedtime.toEpochMilli()
        fun item(json: String) = SyncItem("k-${json.hashCode()}", SleepNoteSyncTypes.NOTE, json.toByteArray())
        val odd = listOf(
            item("""{"anchor":$anchor,"updatedAt":${later.toEpochMilli()}}"""),
            item("""{"anchor":$anchor,"text":null,"updatedAt":${later.toEpochMilli()}}"""),
            item("""{"anchor":"$anchor","text":"x","updatedAt":${later.toEpochMilli()}}"""),
            item("""{"text":"x"}"""),
            item("not json"),
        )

        assertThat(store(phoneB).writeItems(odd)).isEmpty()
        assertThat(phoneB.stored[bedtime]).isEqualTo(note)
        assertThat(decodeSleepNote(encodeSleepNote(SleepNote(bedtime, "", later)))).isEqualTo(SleepNote(bedtime, "", later))
    }
}
