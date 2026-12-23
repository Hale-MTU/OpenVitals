package tech.mmarca.openvitals.data.mirror.sync

import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Volume
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.MirrorSampleRecords
import tech.mmarca.openvitals.data.mirror.aggregate.MirrorAggregates
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.PushError
import tech.mmarca.openvitals.data.mirror.db.SyncState
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase
import tech.mmarca.openvitals.data.mirror.read.MirrorHealthConnectClient
import tech.mmarca.openvitals.healthconnect.AggregatingFakeHealthConnectClient
import tech.mmarca.openvitals.healthconnect.HealthConnectAccess
import tech.mmarca.openvitals.healthconnect.HealthConnectAggregates
import tech.mmarca.openvitals.healthconnect.HealthConnectDiagnostics
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.reflect.KClass

/** A write is stored in the copy first and given to Health Connect by the outbox. */
class MirrorOutboxTest {

    private val database = openMirrorTestDatabase()
    private val fake = FakeHealthConnectClient(packageName = OwnPackage)
    private val healthConnect = Refusing(AggregatingFakeHealthConnectClient(fake, platformTimeRange = true))
    private val support = HealthConnectReaderSupport(
        clientProvider = { healthConnect },
        diagnostics = mockk<HealthConnectDiagnostics> { every { summary() } returns "test" },
        rateLimitMessage = { "rate limited" },
        pacingGapMillis = 0L,
    )
    private val aggregates = MirrorAggregates(HealthConnectAggregates { healthConnect }, database.aggregateDao())
    private val outbox = MirrorOutbox(database, support, aggregates)
    private var writes = 0
    private val mirror = MirrorHealthConnectClient(
        source = healthConnect,
        records = database.recordDao(),
        states = database.stateDao(),
        ownPackage = OwnPackage,
        aggregates = aggregates,
        database = database,
        outbox = outbox,
        onLocalWrite = { writes++ },
    )
    private val access = MirrorTestAccess()
    private val engine = MirrorPullEngine(database, support, access)

    @Before
    fun setUp() {
        HealthConnectRateLimitBackoff.resetForTest()
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
    }

    @After
    fun tearDown() {
        database.close()
        unmockkStatic(Log::class)
        HealthConnectRateLimitBackoff.resetForTest()
    }

    private fun weight(kilograms: Double, clientId: String? = null, version: Long = 0, time: String = "2026-11-02T07:00:00Z") =
        WeightRecord(
            time = Instant.parse(time),
            zoneOffset = ZoneOffset.UTC,
            weight = Mass.kilograms(kilograms),
            metadata = if (clientId == null) Metadata.manualEntry() else Metadata.manualEntry(clientId, version),
        )

    private suspend fun <T : Record> inHealthConnect(type: KClass<T>): List<T> =
        fake.readRecords(ReadRecordsRequest(type, TimeRangeFilter.after(Instant.EPOCH))).records

    private suspend fun row(id: String) = database.recordDao().byAnyId(id)!!

    @Test
    fun `a record Health Connect takes at once is known by Health Connect's id`() = runTest {
        val id = mirror.insertRecords(listOf(weight(80.0))).recordIdsList.single()

        val inHc = inHealthConnect(WeightRecord::class).single()
        assertThat(inHc.weight.inKilograms).isEqualTo(80.0)
        assertThat(inHc.metadata.clientRecordId).startsWith(MirrorHealthConnectClient.LocalClientIdPrefix)
        assertThat(id).isEqualTo(inHc.metadata.id)
        assertThat(row(id).syncState).isEqualTo(SyncState.Synced)
        assertThat(mirror.readRecord(WeightRecord::class, id).record.metadata.id).isEqualTo(id)
        assertThat(writes).isEqualTo(1)
    }

    @Test
    fun `while Health Connect refuses, a write waits in the copy and goes once it may`() = runTest {
        HealthConnectRateLimitBackoff.markRateLimited(IllegalStateException("rate limited"), { "rate limited" })

        val id = mirror.insertRecords(listOf(weight(80.0))).recordIdsList.single()

        assertThat(inHealthConnect(WeightRecord::class)).isEmpty()
        assertThat(row(id).syncState).isEqualTo(SyncState.Pending)
        HealthConnectRateLimitBackoff.resetForTest()
        outbox.push()
        val inHc = inHealthConnect(WeightRecord::class).single()
        assertThat(row(id).syncState).isEqualTo(SyncState.Synced)
        // Known by Health Connect's id now; the id handed out first still finds it.
        assertThat(row(id).mirrorId).isEqualTo(inHc.metadata.id)
        assertThat(mirror.readRecord(WeightRecord::class, id).record.metadata.id).isEqualTo(inHc.metadata.id)
    }

    @Test
    fun `a workout waits while a record of its own does, and not for others`() = runTest {
        val start = Instant.parse("2026-11-02T07:00:00Z")
        val end = start.plusSeconds(1_800)
        fun distance(from: Instant, to: Instant) =
            DistanceRecord(from, ZoneOffset.UTC, to, ZoneOffset.UTC, Length.meters(500.0), Metadata.manualEntry())
        val types = listOf(MirrorRecordType.ExerciseSession.code, MirrorRecordType.Distance.code)
        val workout = mirror.insertRecords(
            listOf(
                ExerciseSessionRecord(
                    startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
                    metadata = Metadata.manualEntry(), exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                ),
            ),
        ).recordIdsList.single()
        assertThat(database.outboxDao().isWaiting(workout, types)).isFalse()

        HealthConnectRateLimitBackoff.markRateLimited(IllegalStateException("rate limited"), { "rate limited" })
        mirror.insertRecords(listOf(weight(80.0, time = "2026-11-02T07:10:00Z")))
        mirror.insertRecords(listOf(distance(end, end.plusSeconds(60))))
        assertThat(database.outboxDao().isWaiting(workout, types)).isFalse()

        mirror.insertRecords(listOf(distance(end.minusSeconds(60), end)))
        assertThat(database.outboxDao().isWaiting(workout, types)).isTrue()
    }

    @Test
    fun `a workout's totals asked without other apps' data are asked again once forgotten`() = runTest {
        val start = Instant.parse("2026-11-02T07:00:00Z")
        val end = start.plusSeconds(1_800)
        val workout = mirror.insertRecords(
            listOf(
                ExerciseSessionRecord(
                    startTime = start, startZoneOffset = ZoneOffset.UTC, endTime = end, endZoneOffset = ZoneOffset.UTC,
                    metadata = Metadata.manualEntry(), exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                ),
            ),
        ).recordIdsList.single()
        suspend fun meters() = aggregates.aggregate(setOf(DistanceRecord.DISTANCE_TOTAL), start, end)[DistanceRecord.DISTANCE_TOTAL]?.inMeters
        assertThat(meters()).isNull()

        // Another app's record, there all along: the copy hears of no change.
        fake.insertRecords(
            listOf(DistanceRecord(start, ZoneOffset.UTC, end, ZoneOffset.UTC, Length.meters(500.0), Metadata.manualEntry())),
        )
        assertThat(meters()).isNull()

        val sync = MirrorSync(
            database = database,
            access = mockk<HealthConnectAccess> {
                every { readerSupport } returns support
                every { mirrorAggregates } returns aggregates
                every { outbox } returns this@MirrorOutboxTest.outbox
            },
            mirrorAccess = mockk(),
            foregroundGate = mockk(),
            changeTime = mockk(relaxed = true),
            context = mockk(),
        )
        sync.forgetWorkoutTotals(workout)

        assertThat(meters()).isEqualTo(500.0)
    }

    @Test
    fun `a batch too big for one call goes in halves, in a few calls`() = runTest {
        waitingWeights(100)
        healthConnect.maxPerCall = 30

        outbox.push()

        assertThat(inHealthConnect(WeightRecord::class)).hasSize(100)
        // 100 refused, two 50s refused, four 25s taken: one call a record would have been 101.
        assertThat(healthConnect.insertCalls).isEqualTo(7)
    }

    @Test
    fun `one record Health Connect refuses is found in a few calls, and the rest go`() = runTest {
        waitingWeights(64, kilograms = { if (it == 37) 999.0 else 70.0 })
        healthConnect.refuseRecord = { (it as WeightRecord).weight.inKilograms == 999.0 }

        outbox.push()

        assertThat(inHealthConnect(WeightRecord::class)).hasSize(63)
        assertThat(database.outboxDao().refusedCount()).isEqualTo(1)
        // Halving down to the one record: 1 + 2 a level for six levels.
        assertThat(healthConnect.insertCalls).isEqualTo(13)
    }

    @Test
    fun `a type without the write grant waits, and the others go`() = runTest {
        healthConnect.refuseWrites += WeightRecord::class

        val weightId = mirror.insertRecords(listOf(weight(80.0))).recordIdsList.single()
        mirror.insertRecords(listOf(hydration()))

        assertThat(row(weightId).pushError).isEqualTo(PushError.Permission)
        assertThat(inHealthConnect(HydrationRecord::class)).hasSize(1)
        healthConnect.refuseWrites.clear()
        outbox.push()
        assertThat(row(weightId).syncState).isEqualTo(SyncState.Pending)
        outbox.push(retryErrors = true)
        assertThat(row(weightId).syncState).isEqualTo(SyncState.Synced)
    }

    @Test
    fun `the same client id twice is one record, and a higher version replaces it`() = runTest {
        val first = mirror.insertRecords(listOf(weight(80.0, "csv_a", version = 0))).recordIdsList.single()
        val again = mirror.insertRecords(listOf(weight(81.0, "csv_a", version = 0))).recordIdsList.single()
        val newer = mirror.insertRecords(listOf(weight(82.0, "csv_a", version = 1))).recordIdsList.single()

        assertThat(again).isEqualTo(first)
        assertThat(newer).isEqualTo(first)
        assertThat(inHealthConnect(WeightRecord::class).map { it.weight.inKilograms }).containsExactly(82.0)
    }

    @Test
    fun `an edit by id reaches Health Connect under the same record`() = runTest {
        val id = mirror.insertRecords(listOf(weight(80.0))).recordIdsList.single()
        val read = mirror.readRecord(WeightRecord::class, id).record

        mirror.updateRecords(listOf(WeightRecord(read.time, read.zoneOffset, Mass.kilograms(79.0), Metadata.manualEntryWithId(id))))

        val inHc = inHealthConnect(WeightRecord::class).single()
        assertThat(inHc.weight.inKilograms).isEqualTo(79.0)
        assertThat(inHc.metadata.id).isEqualTo(row(id).hcId)
    }

    @Test
    fun `a delete leaves the copy at once and Health Connect when it may, and a pull does not bring it back`() = runTest {
        val id = mirror.insertRecords(listOf(weight(80.0))).recordIdsList.single()
        engine.pull()
        HealthConnectRateLimitBackoff.markRateLimited(IllegalStateException("rate limited"), { "rate limited" })

        mirror.deleteRecords(WeightRecord::class, listOf(id), emptyList())

        assertThat(database.recordDao().byAnyId(id)).isNull()
        assertThat(inHealthConnect(WeightRecord::class)).hasSize(1)
        // A pull that runs before the deletion reaches Health Connect sees the record still there.
        HealthConnectRateLimitBackoff.resetForTest()
        database.stateDao().changeTokens().forEach { fake.expireToken(it.token) }
        engine.pull()
        assertThat(database.recordDao().byAnyId(id)).isNull()
        outbox.push()
        assertThat(inHealthConnect(WeightRecord::class)).isEmpty()
    }

    @Test
    fun `a change waiting to be given is not overwritten by a pull`() = runTest {
        val id = mirror.insertRecords(listOf(weight(80.0))).recordIdsList.single()
        engine.pull()
        HealthConnectRateLimitBackoff.markRateLimited(IllegalStateException("rate limited"), { "rate limited" })
        val read = mirror.readRecord(WeightRecord::class, id).record
        mirror.updateRecords(listOf(WeightRecord(read.time, read.zoneOffset, Mass.kilograms(75.0), Metadata.manualEntryWithId(id))))

        HealthConnectRateLimitBackoff.resetForTest()
        database.stateDao().changeTokens().forEach { fake.expireToken(it.token) }
        engine.pull()

        assertThat((mirror.readRecord(WeightRecord::class, id).record).weight.inKilograms).isEqualTo(75.0)
    }

    @Test
    fun `the change log's copy of a record written here is the same row`() = runTest {
        engine.pull()
        HealthConnectRateLimitBackoff.markRateLimited(IllegalStateException("rate limited"), { "rate limited" })
        val id = mirror.insertRecords(listOf(weight(80.0))).recordIdsList.single()
        HealthConnectRateLimitBackoff.resetForTest()
        outbox.push()

        engine.pull()

        assertThat(database.recordDao().count()).isEqualTo(1)
        assertThat(row(id).syncState).isEqualTo(SyncState.Synced)
        assertThat(row(id).mirrorId).isEqualTo(inHealthConnect(WeightRecord::class).single().metadata.id)
    }

    @Test
    fun `a record Health Connect took before its id was saved here is matched by its client id`() = runTest {
        engine.pull()
        HealthConnectRateLimitBackoff.markRateLimited(IllegalStateException("rate limited"), { "rate limited" })
        val id = mirror.insertRecords(listOf(weight(80.0, "csv_b"))).recordIdsList.single()
        // As if the push reached Health Connect and the app died before saving the id it got.
        fake.insertRecords(listOf(weight(80.0, "csv_b")))
        HealthConnectRateLimitBackoff.resetForTest()

        engine.pull()

        assertThat(database.recordDao().count()).isEqualTo(1)
        assertThat(row(id).syncState).isEqualTo(SyncState.Synced)
    }

    @Test
    fun `a drink moved to another day by its client id leaves the total of the day it was on`() = runTest {
        mirror.insertRecords(listOf(drink(DayA, Metadata.manualEntry("drink", 0))))
        assertThat(litersByDay()).containsExactly(1.0, null, null).inOrder()

        mirror.insertRecords(listOf(drink(DayB, Metadata.manualEntry("drink", 1))))

        assertThat(litersByDay()).containsExactly(null, 1.0, null).inOrder()
    }

    @Test
    fun `a drink moved to another day by its id leaves the total of the day it was on`() = runTest {
        val id = mirror.insertRecords(listOf(drink(DayA))).recordIdsList.single()
        assertThat(litersByDay()).containsExactly(1.0, null, null).inOrder()

        mirror.updateRecords(listOf(drink(DayB, Metadata.manualEntryWithId(id))))

        assertThat(litersByDay()).containsExactly(null, 1.0, null).inOrder()
    }

    @Test
    fun `totals asked while a move waits are asked again once Health Connect takes it`() = runTest {
        mirror.insertRecords(listOf(drink(DayA, Metadata.manualEntry("drink", 0))))
        healthConnect.refuseWrites += HydrationRecord::class
        mirror.insertRecords(listOf(drink(DayB, Metadata.manualEntry("drink", 1))))
        // Health Connect still has it on the first day, and that answer is kept.
        assertThat(litersByDay()).containsExactly(1.0, null, null).inOrder()
        mirror.insertRecords(listOf(drink(DayC, Metadata.manualEntry("drink", 2))))

        healthConnect.refuseWrites.clear()
        outbox.push(retryErrors = true)

        assertThat(litersByDay()).containsExactly(null, null, 1.0).inOrder()
    }

    @Test
    fun `totals asked while a delete waits are asked again once Health Connect takes it`() = runTest {
        val id = mirror.insertRecords(listOf(drink(DayA))).recordIdsList.single()
        healthConnect.refuseWrites += HydrationRecord::class
        mirror.deleteRecords(HydrationRecord::class, listOf(id), emptyList())
        assertThat(litersByDay()).containsExactly(1.0, null, null).inOrder()

        healthConnect.refuseWrites.clear()
        outbox.push(retryErrors = true)

        assertThat(litersByDay()).containsExactly(null, null, null).inOrder()
    }

    private fun hydration() = drink(MirrorSampleRecords.Start)

    private fun drink(at: Instant, metadata: Metadata = Metadata.manualEntry()) = HydrationRecord(
        startTime = at,
        startZoneOffset = ZoneOffset.UTC,
        endTime = at.plusSeconds(60),
        endZoneOffset = ZoneOffset.UTC,
        volume = Volume.liters(1.0),
        metadata = metadata,
    )

    /** The kept hydration total of each of the three days from [DayA]'s, as the Hydration screen asks for them. */
    private suspend fun litersByDay(): List<Double?> {
        val from = DayA.truncatedTo(ChronoUnit.DAYS)
        val day = Duration.ofDays(1)
        val buckets = aggregates
            .aggregateGroupByDuration(setOf(HydrationRecord.VOLUME_TOTAL), from, from.plus(day.multipliedBy(3)), day)
            .associate { it.startTime to it.result[HydrationRecord.VOLUME_TOTAL]?.inLiters }
        return List(3) { index -> buckets[from.plus(day.multipliedBy(index.toLong()))] }
    }

    /** Health Connect, refusing writes of the listed types as a missing write grant does. */
    private class Refusing(private val inner: HealthConnectClient) : HealthConnectClient by inner {
        val refuseWrites = mutableSetOf<KClass<out Record>>()

        /** Records one call may hold, as Health Connect caps a call's records in bytes. */
        var maxPerCall = Int.MAX_VALUE

        /** A record Health Connect will not take at all. */
        var refuseRecord: (Record) -> Boolean = { false }

        var insertCalls = 0

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
            insertCalls++
            if (records.any { it::class in refuseWrites }) throw SecurityException("Caller doesn't have permission")
            if (records.size > maxPerCall) {
                throw IllegalStateException("Records chunk size exceeded the max chunk limit: $maxPerCall, was: ${records.size}")
            }
            if (records.any(refuseRecord)) throw IllegalArgumentException("Invalid record")
            return inner.insertRecords(records)
        }

        override suspend fun deleteRecords(
            recordType: KClass<out Record>,
            recordIdsList: List<String>,
            clientRecordIdsList: List<String>,
        ) {
            if (recordType in refuseWrites) throw SecurityException("Caller doesn't have permission")
            inner.deleteRecords(recordType, recordIdsList, clientRecordIdsList)
        }
    }

    /** [count] weigh-ins saved while Health Connect refused, so they wait to go in one push. */
    private suspend fun waitingWeights(count: Int, kilograms: (Int) -> Double = { 70.0 + it / 10.0 }) {
        HealthConnectRateLimitBackoff.markRateLimited(IllegalStateException("rate limited"), { "rate limited" })
        mirror.insertRecords(List(count) { weight(kilograms(it), clientId = "w$it", time = "2026-11-02T07:00:00Z") })
        HealthConnectRateLimitBackoff.resetForTest()
        healthConnect.insertCalls = 0
    }

    private companion object {
        const val OwnPackage = "tech.mmarca.openvitals"
        val DayA: Instant = Instant.parse("2026-11-02T10:00:00Z")
        val DayB: Instant = DayA.plus(1, ChronoUnit.DAYS)
        val DayC: Instant = DayA.plus(2, ChronoUnit.DAYS)
    }
}
