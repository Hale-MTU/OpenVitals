package tech.mmarca.openvitals.data.mirror.sync

import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.time.TimeRangeFilter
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
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.PushError
import tech.mmarca.openvitals.data.mirror.db.SyncState
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase
import tech.mmarca.openvitals.data.mirror.read.MirrorHealthConnectClient
import tech.mmarca.openvitals.healthconnect.AggregatingFakeHealthConnectClient
import tech.mmarca.openvitals.healthconnect.HealthConnectDiagnostics
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import java.time.Instant
import java.time.ZoneOffset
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
    private val outbox = MirrorOutbox(database, support)
    private var writes = 0
    private val mirror = MirrorHealthConnectClient(
        source = healthConnect,
        records = database.recordDao(),
        states = database.stateDao(),
        ownPackage = OwnPackage,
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

    private fun hydration() = HydrationRecord(
        startTime = MirrorSampleRecords.Start,
        startZoneOffset = ZoneOffset.UTC,
        endTime = MirrorSampleRecords.Start.plusSeconds(60),
        endZoneOffset = ZoneOffset.UTC,
        volume = Volume.milliliters(250.0),
        metadata = Metadata.manualEntry(),
    )

    /** Health Connect, refusing writes of the listed types as a missing write grant does. */
    private class Refusing(private val inner: HealthConnectClient) : HealthConnectClient by inner {
        val refuseWrites = mutableSetOf<KClass<out Record>>()

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
            if (records.any { it::class in refuseWrites }) throw SecurityException("Caller doesn't have permission")
            return inner.insertRecords(records)
        }
    }

    private companion object {
        const val OwnPackage = "tech.mmarca.openvitals"
    }
}
