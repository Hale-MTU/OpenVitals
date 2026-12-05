package tech.mmarca.openvitals.data.mirror.db

import androidx.health.connect.client.records.Record
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.MirrorSampleRecords
import tech.mmarca.openvitals.data.mirror.MirrorSampleRecords.Start
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase

class MirrorRecordDaoTest {

    private val database = openMirrorTestDatabase()
    private val dao = database.recordDao()

    @After
    fun tearDown() = database.close()

    private suspend fun insert(vararg records: Record) = dao.upsert(records.map { it.toMirrorRow() })

    private fun steps(id: String, minute: Long, origin: String = MirrorSampleRecords.WatchPackage) =
        MirrorSampleRecords.steps(
            start = Start.plusSeconds(minute * 60),
            end = Start.plusSeconds(minute * 60 + 30),
            metadata = MirrorSampleRecords.metadata(id = id, origin = origin, clientRecordId = "client-$id"),
        )

    private suspend fun stepsBetween(fromMinute: Long, toMinute: Long): List<String> =
        dao.pageAscending(
            type = MirrorRecordType.Steps.code,
            fromMillis = Start.plusSeconds(fromMinute * 60).toEpochMilli(),
            toMillis = Start.plusSeconds(toMinute * 60).toEpochMilli(),
            afterMillis = Long.MIN_VALUE,
            afterRowId = 0,
            limit = 100,
        ).map { it.mirrorId }

    @Test
    fun `a record of every type is stored and read back equal`() = runTest {
        val records = MirrorSampleRecords.all().mapIndexed { index, record -> record to "hc-$index" }
        // Each sample carries the same id; a stored record needs its own.
        val rows = records.map { (record, id) -> record.toMirrorRow().withId(id) }

        dao.upsert(rows)

        assertThat(dao.count()).isEqualTo(MirrorRecordType.entries.size.toLong())
        for ((record, id) in records) {
            val back = dao.byMirrorId(id)!!.toRecord()
            assertWithMessage(record::class.java.simpleName).that(back.sameAs(record)).isTrue()
        }
    }

    @Test
    fun `a range holds the records that start in it, the end left out`() = runTest {
        insert(steps("a", minute = 0), steps("b", minute = 10), steps("c", minute = 20))

        assertThat(stepsBetween(0, 20)).containsExactly("a", "b").inOrder()
        assertThat(stepsBetween(10, 21)).containsExactly("b", "c").inOrder()
        assertThat(stepsBetween(1, 10)).isEmpty()
    }

    @Test
    fun `a range does not hold another type`() = runTest {
        insert(steps("a", minute = 0), MirrorSampleRecords.weight(metadata = MirrorSampleRecords.metadata(id = "w")))

        assertThat(stepsBetween(0, 60)).containsExactly("a")
    }

    @Test
    fun `pages walk every row once, in time order, through rows that share a start`() = runTest {
        insert(*Array(7) { index -> steps("s$index", minute = (index / 3).toLong()) })

        val seen = mutableListOf<String>()
        var afterMillis = Long.MIN_VALUE
        var afterRowId = 0L
        while (true) {
            val page = dao.pageAscending(MirrorRecordType.Steps.code, Long.MIN_VALUE, Long.MAX_VALUE, afterMillis, afterRowId, 2)
            if (page.isEmpty()) break
            seen += page.map { it.mirrorId }
            afterMillis = page.last().startMillis
            afterRowId = page.last().rowId
        }

        assertThat(seen).containsExactly("s0", "s1", "s2", "s3", "s4", "s5", "s6").inOrder()
    }

    @Test
    fun `newest first, pages walk every row once through rows that share a start, inside the range`() = runTest {
        insert(*Array(7) { index -> steps("s$index", minute = (index / 3).toLong()) }, steps("late", minute = 30))
        val toMillis = dao.pageAscending(MirrorRecordType.Steps.code, Long.MIN_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, 0, 100)
            .first { it.mirrorId == "late" }.startMillis

        val seen = mutableListOf<String>()
        var beforeMillis = Long.MAX_VALUE
        var beforeRowId = Long.MAX_VALUE
        while (true) {
            val page = dao.pageDescending(MirrorRecordType.Steps.code, Long.MIN_VALUE, toMillis, beforeMillis, beforeRowId, 2)
            if (page.isEmpty()) break
            seen += page.map { it.mirrorId }
            beforeMillis = page.last().startMillis
            beforeRowId = page.last().rowId
        }

        assertThat(seen).containsExactly("s6", "s5", "s4", "s3", "s2", "s1", "s0").inOrder()
    }

    @Test
    fun `newest first gives the latest record`() = runTest {
        insert(steps("old", minute = 0), steps("new", minute = 30))

        val latest = dao.pageDescending(
            MirrorRecordType.Steps.code, Long.MIN_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, 1,
        )

        assertThat(latest.single().mirrorId).isEqualTo("new")
    }

    @Test
    fun `a record stored again replaces the one before`() = runTest {
        insert(steps("a", minute = 0))

        dao.upsert(listOf(MirrorSampleRecords.steps(count = 99, metadata = MirrorSampleRecords.metadata(id = "a")).toMirrorRow()))

        assertThat(dao.count()).isEqualTo(1)
        assertThat((dao.byMirrorId("a")!!.toRecord() as androidx.health.connect.client.records.StepsRecord).count)
            .isEqualTo(99)
    }

    @Test
    fun `deleting by Health Connect id removes those rows and ignores unknown ids`() = runTest {
        insert(steps("a", minute = 0), steps("b", minute = 1))

        val removed = dao.deleteByHcIds(listOf("a", "never-held"))

        assertThat(removed).isEqualTo(1)
        assertThat(stepsBetween(0, 60)).containsExactly("b")
    }

    @Test
    fun `records are found by client record id within their type`() = runTest {
        insert(steps("a", minute = 0), steps("b", minute = 1))

        val found = dao.byClientRecordIds(MirrorRecordType.Steps.code, listOf("client-b", "client-zzz"))

        assertThat(found.map { it.mirrorId }).containsExactly("b")
        assertThat(dao.byClientRecordIds(MirrorRecordType.Weight.code, listOf("client-b"))).isEmpty()
    }

    @Test
    fun `clearing other apps' records of a type keeps this app's own`() = runTest {
        insert(steps("theirs", minute = 0), steps("ours", minute = 1, origin = "tech.mmarca.openvitals"))

        dao.deleteOthersOfType(MirrorRecordType.Steps.code, ownPackage = "tech.mmarca.openvitals")

        assertThat(stepsBetween(0, 60)).containsExactly("ours")
    }

    private fun MirrorRecordEntity.withId(id: String) = MirrorRecordEntity(
        mirrorId = id, hcId = id, type = type, startMillis = startMillis, endMillis = endMillis,
        startOffsetSeconds = startOffsetSeconds, endOffsetSeconds = endOffsetSeconds,
        originPackage = originPackage, lastModifiedMillis = lastModifiedMillis,
        clientRecordId = clientRecordId, clientRecordVersion = clientRecordVersion,
        recordingMethod = recordingMethod, deviceType = deviceType,
        deviceManufacturer = deviceManufacturer, deviceModel = deviceModel,
        payloadVersion = payloadVersion, payload = payload,
    )

    /** Equal but for the id, which the row was given. */
    private fun Record.sameAs(other: Record): Boolean {
        val mine = toMirrorRow()
        val theirs = other.toMirrorRow()
        return mine.type == theirs.type && mine.startMillis == theirs.startMillis && mine.endMillis == theirs.endMillis &&
            mine.originPackage == theirs.originPackage && mine.clientRecordId == theirs.clientRecordId &&
            mine.payload.contentEquals(theirs.payload)
    }
}
