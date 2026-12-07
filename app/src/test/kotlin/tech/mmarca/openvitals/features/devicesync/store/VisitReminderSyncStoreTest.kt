package tech.mmarca.openvitals.features.devicesync.store

import android.util.Log
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.FakeVisitReminderRepository
import tech.mmarca.openvitals.domain.medical.ReminderLeadUnit
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.VisitReminderLead
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem

/** Visit reminders between two phones: the newer edit wins, a removal travels, and what a phone showed stays its own. */
class VisitReminderSyncStoreTest {

    private val phoneA = FakeVisitReminderRepository()
    private val phoneB = FakeVisitReminderRepository()
    private val setAt = Instant.parse("2026-09-01T10:00:00Z")
    private val later = setAt.plusSeconds(3600)
    private val visit = LocalDate.of(2027, 3, 15)
    private val reminder = VisitReminder.of("v1", visit, VisitReminderLead(1, ReminderLeadUnit.MONTHS), setAt)

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    private suspend fun send(from: FakeVisitReminderRepository, to: FakeVisitReminderRepository): Set<String> {
        val items = VisitReminderSyncStore(from).readItemChunks(VisitReminderSyncTypes.all.toSet(), 50).toList().flatten()
        return VisitReminderSyncStore(to).writeItems(items)
    }

    @Test
    fun `a reminder arrives as it was set, without what the other phone showed`() = runTest {
        phoneA.stored["v1"] = reminder.copy(notifiedAt = later)

        val written = send(phoneA, phoneB)

        assertThat(written).containsExactly(visitReminderKey(reminder))
        assertThat(phoneB.stored["v1"]).isEqualTo(reminder)
        // The same edit is the same item, so the next sync finds it already there.
        assertThat(VisitReminderSyncStore(phoneB).readKeys(VisitReminderSyncTypes.all.toSet()).toList()).containsExactly(visitReminderKey(reminder))
    }

    @Test
    fun `the newer edit wins in either direction, and a removal is an edit`() = runTest {
        phoneA.stored["v1"] = reminder
        phoneB.stored["v1"] = VisitReminder.removed("v1", later)

        assertThat(send(phoneA, phoneB)).isEmpty()
        assertThat(phoneB.stored["v1"]?.isRemoved).isTrue()

        send(phoneB, phoneA)
        assertThat(phoneA.stored["v1"]).isEqualTo(VisitReminder.removed("v1", later))
    }

    @Test
    fun `a phone that showed the reminder is not reminded again unless its day moved`() = runTest {
        phoneB.stored["v1"] = reminder.copy(notifiedAt = setAt.plusSeconds(60))

        phoneA.stored["v1"] = reminder.copy(updatedAt = later)
        send(phoneA, phoneB)
        assertThat(phoneB.stored["v1"]?.notifiedAt).isEqualTo(setAt.plusSeconds(60))

        phoneA.stored["v1"] = VisitReminder.of("v1", visit, VisitReminderLead(2, ReminderLeadUnit.WEEKS), later.plusSeconds(60))
        send(phoneA, phoneB)
        assertThat(phoneB.stored["v1"]?.notifiedAt).isNull()
        assertThat(phoneB.stored["v1"]?.remindOn).isEqualTo(LocalDate.of(2027, 3, 1))
    }

    @Test
    fun `what this build cannot read is skipped, never taken for a removal`() = runTest {
        phoneB.stored["v1"] = reminder
        fun item(json: String) = SyncItem("k-${json.hashCode()}", VisitReminderSyncTypes.REMINDER, json.toByteArray())
        val odd = listOf(
            item("""{"visitId":"v1","leadCount":2,"leadUnit":"quarters","remindOn":"2027-01-01","updatedAt":${later.toEpochMilli()}}"""),
            item("""{"visitId":"v1","leadCount":0,"leadUnit":"d","remindOn":"2027-01-01","updatedAt":${later.toEpochMilli()}}"""),
            item("""{"leadCount":1,"leadUnit":"d"}"""),
            item("not json"),
            item("""{"visitId":"v1","repeatMonths":0,"updatedAt":${later.toEpochMilli()}}"""),
        )

        assertThat(VisitReminderSyncStore(phoneB).writeItems(odd)).isEmpty()
        assertThat(phoneB.stored["v1"]).isEqualTo(reminder)
        assertThat(decodeVisitReminder(encodeVisitReminder(VisitReminder.removed("v1", later)))).isEqualTo(VisitReminder.removed("v1", later))
    }

    @Test
    fun `a repeat travels with its reminder, and alone when the visit has no reminder`() = runTest {
        val yearly = reminder.copy(repeatMonths = 12)
        val repeatOnly = VisitReminder.of("v2", visit, lead = null, now = setAt, repeatMonths = 6)
        phoneA.stored["v1"] = yearly
        phoneA.stored["v2"] = repeatOnly

        send(phoneA, phoneB)

        assertThat(phoneB.stored["v1"]).isEqualTo(yearly)
        assertThat(phoneB.stored["v2"]).isEqualTo(repeatOnly)
        assertThat(phoneB.stored["v2"]?.isRemoved).isFalse()
    }
}
