package tech.mmarca.openvitals.data.mirror.read

import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.time.TimeRangeFilter
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.MirrorSampleRecords
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.MirrorTypeStateEntity
import tech.mmarca.openvitals.data.mirror.db.toMirrorRow
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase
import tech.mmarca.openvitals.healthconnect.AggregatingFakeHealthConnectClient
import tech.mmarca.openvitals.healthconnect.HcFixture
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

/**
 * The copy answers a read as Health Connect would. Health Connect here is Google's fake with the
 * platform's range rule, seeded with the real export one writer at a time.
 */
class MirrorHealthConnectClientTest {

    private val database = openMirrorTestDatabase()
    private val fake = FakeHealthConnectClient()
    private val source = AggregatingFakeHealthConnectClient(fake, platformTimeRange = true)
    private val mirror = MirrorHealthConnectClient(
        source = source,
        records = database.recordDao(),
        states = database.stateDao(),
        zone = { ZoneId.of("Europe/Madrid") },
    )

    @After
    fun tearDown() = database.close()

    private suspend fun seedSource(records: List<Record>) {
        records.groupBy { it.metadata.dataOrigin.packageName }.forEach { (writer, written) ->
            fake.setPackageName(writer)
            fake.insertRecords(written)
        }
    }

    /** Everything the source holds, copied, every type marked whole. */
    private suspend fun copyEverything() {
        for (type in MirrorRecordType.entries) {
            val all = sourceRead(type.recordClass, TimeRangeFilter.after(Instant.EPOCH))
            database.recordDao().upsert(all.map { it.toMirrorRow() })
            database.stateDao().putTypeState(MirrorTypeStateEntity(type.code, coveredFromMillis = null, complete = true))
        }
    }

    private suspend fun <T : Record> sourceRead(type: KClass<T>, filter: TimeRangeFilter, ascending: Boolean = true) =
        source.readRecords(ReadRecordsRequest(type, filter, ascendingOrder = ascending)).records

    /** Every page of a read, from [client]. */
    private suspend fun <T : Record> allPages(
        client: androidx.health.connect.client.HealthConnectClient,
        type: KClass<T>,
        filter: TimeRangeFilter,
        pageSize: Int = 1_000,
        ascending: Boolean = true,
        origins: Set<DataOrigin> = emptySet(),
    ): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val page = client.readRecords(
                ReadRecordsRequest(type, filter, origins, ascending, pageSize, token),
            )
            out += page.records
            token = page.pageToken
        } while (token != null)
        return out
    }

    /** A record of its own: the fake merges records that share a client id. */
    private fun owned(clientRecordId: String) = MirrorSampleRecords.metadata(clientRecordId = clientRecordId)

    private fun startOf(record: Record): Instant = HealthRecordInternals.startTime(record)

    @Test
    fun `the records overlapping a window are listed from the copy, long ones reaching in included`() = runTest {
        val window = Instant.parse("2026-11-02T10:00:00Z")
        fun hr(start: String, hours: Long, id: String) = MirrorSampleRecords.heartRate(
            start = Instant.parse(start),
            samples = 2,
            stepMillis = hours * 3_600_000L,
            metadata = MirrorSampleRecords.metadata(clientRecordId = id),
        )
        seedSource(
            listOf(
                hr("2026-11-01T18:00:00Z", 9, "reaches-in"), // 18:00 to 12:00 the next day
                hr("2026-11-02T10:30:00Z", 1, "inside"),
                hr("2026-11-02T06:00:00Z", 1, "ends-before"), // 06:00 to 08:00
                hr("2026-11-02T11:00:00Z", 1, "starts-after"),
                hr("2026-10-31T00:00:00Z", 30, "too-early"), // reaches in, but starts before the reach back
            ),
        )
        copyEverything()

        val found = mirror.readOverlapping(
            HeartRateRecord::class,
            earliestStart = window.minusSeconds(30 * 3_600L),
            start = window,
            end = window.plusSeconds(3_600L),
        )

        assertThat(found!!.map { it.metadata.clientRecordId }).containsExactly("reaches-in", "inside").inOrder()
    }

    @Test
    fun `a window the copy does not hold yet is left to Health Connect`() = runTest {
        val found = mirror.readOverlapping(
            HeartRateRecord::class,
            earliestStart = Instant.parse("2026-11-01T00:00:00Z"),
            start = Instant.parse("2026-11-02T00:00:00Z"),
            end = Instant.parse("2026-11-03T00:00:00Z"),
        )

        assertThat(found).isNull()
    }

    @Test
    fun `every type of the real export reads the same from the copy as from Health Connect`() = runTest {
        seedSource(HcFixture.allRecords())
        copyEverything()
        val everything = TimeRangeFilter.after(Instant.EPOCH)

        for (type in MirrorRecordType.entries) {
            val expected = sourceRead(type.recordClass, everything)
            val actual = allPages(mirror, type.recordClass, everything, pageSize = 7)

            assertWithMessage(type.name).that(actual).containsExactlyElementsIn(expected)
            assertWithMessage("${type.name} in time order").that(actual.map(::startOf)).isInOrder()
        }
    }

    @Test
    fun `a day of the real export, both ways round, reads the same`() = runTest {
        val records = HcFixture.allRecords()
        seedSource(records)
        copyEverything()
        val busiest = records.groupBy { startOf(it).atZone(ZoneOffset.UTC).toLocalDate() }.maxBy { it.value.size }.key
        val day = TimeRangeFilter.between(
            busiest.atStartOfDay(ZoneOffset.UTC).toInstant(),
            busiest.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant(),
        )

        for (type in MirrorRecordType.entries) {
            for (ascending in listOf(true, false)) {
                val expected = sourceRead(type.recordClass, day, ascending)
                val actual = allPages(mirror, type.recordClass, day, pageSize = 3, ascending = ascending)
                assertWithMessage("${type.name} ascending=$ascending").that(actual).containsExactlyElementsIn(expected)
                val starts = actual.map(::startOf)
                if (ascending) assertThat(starts).isInOrder() else assertThat(starts.reversed()).isInOrder()
            }
        }
    }

    @Test
    fun `the origin filter keeps only the apps asked for`() = runTest {
        val records = HcFixture.allRecords()
        seedSource(records)
        copyEverything()
        val writer = records.groupBy { it.metadata.dataOrigin.packageName }.maxBy { it.value.size }.key
        val everything = TimeRangeFilter.after(Instant.EPOCH)

        for (type in MirrorRecordType.entries) {
            val actual = allPages(mirror, type.recordClass, everything, pageSize = 5, origins = setOf(DataOrigin(writer)))
            val expected = sourceRead(type.recordClass, everything).filter { it.metadata.dataOrigin.packageName == writer }
            assertWithMessage(type.name).that(actual).containsExactlyElementsIn(expected)
        }
    }

    @Test
    fun `the latest record before a moment is the newest one`() = runTest {
        val old = MirrorSampleRecords.weight(time = Instant.parse("2026-01-01T08:00:00Z"), kilograms = 80.0, metadata = owned("old"))
        val new = MirrorSampleRecords.weight(time = Instant.parse("2026-03-01T08:00:00Z"), kilograms = 78.0, metadata = owned("new"))
        seedSource(listOf(old, new))
        copyEverything()

        val latest = mirror.readRecords(
            ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.before(Instant.parse("2026-06-01T00:00:00Z")), ascendingOrder = false, pageSize = 1),
        ).records.single()

        assertThat(latest.weight.inKilograms).isEqualTo(78.0)
    }

    @Test
    fun `a range in local time matches the record's local start`() = runTest {
        // 23:30 local on the 1st at +02:00 is 21:30 UTC: inside the local day, whatever UTC says.
        val late = MirrorSampleRecords.steps(
            start = Instant.parse("2026-06-01T21:30:00Z"),
            end = Instant.parse("2026-06-01T21:45:00Z"),
            metadata = MirrorSampleRecords.metadata(id = "late"),
        ).let { StepsRecord(it.startTime, ZoneOffset.ofHours(2), it.endTime, ZoneOffset.ofHours(2), it.count, it.metadata) }
        val nextDay = MirrorSampleRecords.steps(
            start = Instant.parse("2026-06-01T22:30:00Z"),
            end = Instant.parse("2026-06-01T22:45:00Z"),
            metadata = MirrorSampleRecords.metadata(id = "next"),
        ).let { StepsRecord(it.startTime, ZoneOffset.ofHours(2), it.endTime, ZoneOffset.ofHours(2), it.count, it.metadata) }
        database.recordDao().upsert(listOf(late.toMirrorRow(), nextDay.toMirrorRow()))
        database.stateDao().putTypeState(MirrorTypeStateEntity(MirrorRecordType.Steps.code, null, complete = true))

        val day = TimeRangeFilter.between(LocalDateTime.parse("2026-06-01T00:00"), LocalDateTime.parse("2026-06-02T00:00"))
        val read = mirror.readRecords(ReadRecordsRequest(StepsRecord::class, day)).records

        assertThat(read.map { it.metadata.id }).containsExactly("late")
    }

    @Test
    fun `a type the copy has not started is read from Health Connect`() = runTest {
        seedSource(listOf(MirrorSampleRecords.weight()))

        val read = mirror.readRecords(ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.after(Instant.EPOCH))).records

        assertThat(read).hasSize(1)
    }

    @Test
    fun `a range older than the copy reaches is read from Health Connect, a newer one from the copy`() = runTest {
        val old = MirrorSampleRecords.weight(time = Instant.parse("2026-01-01T08:00:00Z"), metadata = owned("old"))
        val new = MirrorSampleRecords.weight(time = Instant.parse("2026-03-01T08:00:00Z"), metadata = owned("new"))
        seedSource(listOf(old, new))
        val newInSource = sourceRead(WeightRecord::class, TimeRangeFilter.after(Instant.parse("2026-02-01T00:00:00Z"))).single()
        database.recordDao().upsert(listOf(newInSource.toMirrorRow()))
        database.stateDao().putTypeState(
            MirrorTypeStateEntity(MirrorRecordType.Weight.code, Instant.parse("2026-02-01T00:00:00Z").toEpochMilli(), complete = false),
        )

        val wide = mirror.readRecords(ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.after(Instant.EPOCH))).records
        val narrow = mirror.readRecords(
            ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.after(Instant.parse("2026-02-01T00:00:00Z"))),
        ).records

        assertThat(wide).hasSize(2)
        assertThat(narrow).containsExactly(newInSource)
        assertThat(narrow.single().metadata.id).isEqualTo(newInSource.metadata.id)
    }

    @Test
    fun `a record is read by id from the copy, and from Health Connect when the copy lacks it`() = runTest {
        seedSource(listOf(MirrorSampleRecords.heartRate(metadata = owned("hr")), MirrorSampleRecords.weight(metadata = owned("w"))))
        val heart = sourceRead(HeartRateRecord::class, TimeRangeFilter.after(Instant.EPOCH)).single()
        val weight = sourceRead(WeightRecord::class, TimeRangeFilter.after(Instant.EPOCH)).single()
        database.recordDao().upsert(listOf(heart.toMirrorRow()))
        // The copy's row is changed, so an answer from the copy is told apart from one from the source.
        fake.deleteRecords(HeartRateRecord::class, listOf(heart.metadata.id), emptyList())

        assertThat(mirror.readRecord(HeartRateRecord::class, heart.metadata.id).record).isEqualTo(heart)
        assertThat(mirror.readRecord(WeightRecord::class, weight.metadata.id).record).isEqualTo(weight)
    }
}
