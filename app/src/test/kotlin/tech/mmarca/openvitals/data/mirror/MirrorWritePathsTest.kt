package tech.mmarca.openvitals.data.mirror

import android.util.Log
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.time.TimeRangeFilter
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.Instant
import kotlin.reflect.KClass
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.read.MirrorHealthConnectClient
import tech.mmarca.openvitals.data.mirror.sync.MirrorOutbox
import tech.mmarca.openvitals.data.mirror.sync.MirrorPullEngine
import tech.mmarca.openvitals.data.mirror.sync.MirrorTestAccess
import tech.mmarca.openvitals.domain.model.BodyMeasurementType
import tech.mmarca.openvitals.domain.model.BodyMeasurementWriteRequest
import tech.mmarca.openvitals.domain.model.HydrationWriteRequest
import tech.mmarca.openvitals.domain.model.MindfulnessSessionWriteRequest
import tech.mmarca.openvitals.domain.model.SleepWriteRequest
import tech.mmarca.openvitals.healthconnect.AggregatingFakeHealthConnectClient
import tech.mmarca.openvitals.healthconnect.BodyHealthReader
import tech.mmarca.openvitals.healthconnect.HealthConnectDiagnostics
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import tech.mmarca.openvitals.healthconnect.HydrationHealthReader
import tech.mmarca.openvitals.healthconnect.MindfulnessHealthReader
import tech.mmarca.openvitals.healthconnect.SleepEntryStore
import tech.mmarca.openvitals.healthconnect.SleepHealthReader

/**
 * The real entry paths (save, edit, delete, each reading the record back by id and checking it
 * is the app's own) through the copy and its outbox. Health Connect ends up holding what the
 * screens show, whether the write went at once or waited out a refusal.
 */
class MirrorWritePathsTest {

    private val database = openMirrorTestDatabase()
    private val fake = FakeHealthConnectClient(packageName = OwnPackage)
    private val source = AggregatingFakeHealthConnectClient(fake, platformTimeRange = true)
    private val plain = HealthConnectReaderSupport(
        clientProvider = { source },
        diagnostics = mockk<HealthConnectDiagnostics> { every { summary() } returns "test" },
        rateLimitMessage = { "rate limited" },
        pacingGapMillis = 0L,
    )
    private val outbox = MirrorOutbox(database, plain)
    private val mirror = MirrorHealthConnectClient(
        source = source,
        records = database.recordDao(),
        states = database.stateDao(),
        ownPackage = OwnPackage,
        database = database,
        outbox = outbox,
    )
    private val support = HealthConnectReaderSupport(
        clientProvider = { mirror },
        sourceProvider = { source },
        diagnostics = mockk<HealthConnectDiagnostics> { every { summary() } returns "test" },
        rateLimitMessage = { "rate limited" },
        localFirst = true,
        pacingGapMillis = 0L,
    )
    private val engine = MirrorPullEngine(database, plain, MirrorTestAccess())
    private val from = Instant.parse("2026-01-01T00:00:00Z")
    private val to = Instant.parse("2027-01-01T00:00:00Z")
    private val time = Instant.parse("2026-11-02T08:00:00Z")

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

    private suspend fun <T : Record> inHealthConnect(type: KClass<T>): List<T> =
        fake.readRecords(ReadRecordsRequest(type, TimeRangeFilter.after(Instant.EPOCH))).records

    private fun refuse() = HealthConnectRateLimitBackoff.markRateLimited(IllegalStateException("rate limited"), { "rate limited" })

    private suspend fun allow() {
        HealthConnectRateLimitBackoff.resetForTest()
        outbox.push()
    }

    @Test
    fun `a drink is saved, changed and deleted, at once and after a refusal alike`() = runTest {
        engine.pull()
        val hydration = HydrationHealthReader(support, OwnPackage)

        hydration.writeHydrationEntry(HydrationWriteRequest(time, 0.25))
        val saved = hydration.readHydrationEntries(from, to).single()
        assertThat(saved.isOwnEntry).isTrue()
        assertThat(inHealthConnect(HydrationRecord::class).single().volume.inLiters).isEqualTo(0.25)

        refuse()
        hydration.updateHydrationEntry(saved.id, HydrationWriteRequest(time, 0.5))
        assertThat(hydration.readHydrationEntries(from, to).single().liters).isEqualTo(0.5)
        assertThat(inHealthConnect(HydrationRecord::class).single().volume.inLiters).isEqualTo(0.25)
        allow()
        assertThat(inHealthConnect(HydrationRecord::class).single().volume.inLiters).isEqualTo(0.5)

        refuse()
        hydration.deleteHydrationEntry(saved.id)
        assertThat(hydration.readHydrationEntries(from, to)).isEmpty()
        allow()
        assertThat(inHealthConnect(HydrationRecord::class)).isEmpty()
    }

    @Test
    fun `a record offered again under its client id replaces it at the same version and not at a lower one`() = runTest {
        engine.pull()
        fun weight(kg: Double, version: Long) = MirrorSampleRecords.weight(
            time = time,
            kilograms = kg,
            metadata = androidx.health.connect.client.records.metadata.Metadata.manualEntry(
                clientRecordId = "csv_weight_1",
                clientRecordVersion = version,
            ),
        )
        val first = mirror.insertRecords(listOf(weight(80.0, 5))).recordIdsList.single()

        // A re-import with a corrected value, at the same version: Health Connect replaces it.
        val again = mirror.insertRecords(listOf(weight(79.5, 5))).recordIdsList.single()
        // An older version of it: Health Connect keeps what it has.
        mirror.insertRecords(listOf(weight(70.0, 4)))

        assertThat(again).isEqualTo(first)
        val kept = mirror.readRecords(ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.after(Instant.EPOCH))).records
        assertThat(kept.map { it.weight.inKilograms }).containsExactly(79.5)
        assertThat(inHealthConnect(WeightRecord::class).map { it.weight.inKilograms }).containsExactly(79.5)
    }

    @Test
    fun `a weigh-in saved while refused is shown, edited and kept whole until it goes`() = runTest {
        engine.pull()
        val body = BodyHealthReader(support, OwnPackage)

        refuse()
        body.writeBodyMeasurementEntries(
            listOf(
                BodyMeasurementWriteRequest(BodyMeasurementType.WEIGHT, time, 80.0),
                BodyMeasurementWriteRequest(BodyMeasurementType.BODY_FAT, time, 18.0),
            ),
        )
        val weight = body.readWeightEntries(from, to).single()
        body.updateBodyMeasurementEntry(weight.id, BodyMeasurementWriteRequest(BodyMeasurementType.WEIGHT, time, 79.5))
        assertThat(body.readWeightEntries(from, to).single().weightKg).isEqualTo(79.5)
        assertThat(inHealthConnect(WeightRecord::class)).isEmpty()

        allow()
        val inHc = inHealthConnect(WeightRecord::class).single()
        assertThat(inHc.weight.inKilograms).isEqualTo(79.5)
        // Known by Health Connect's id from now on; the id the screen had still finds it.
        assertThat(body.readWeightEntries(from, to).single().id).isEqualTo(inHc.metadata.id)
        assertThat(body.readBodyMeasurementEntry(BodyMeasurementType.WEIGHT, weight.id)).isNotNull()
        body.updateBodyMeasurementEntry(inHc.metadata.id, BodyMeasurementWriteRequest(BodyMeasurementType.WEIGHT, time, 79.0))
        assertThat(body.readBodyMeasurementEntry(BodyMeasurementType.WEIGHT, weight.id)).isNotNull()
    }

    @Test
    fun `a mindfulness session keeps its id from save to delete`() = runTest {
        engine.pull()
        val mindfulness = MindfulnessHealthReader(support, OwnPackage)

        mindfulness.writeMindfulnessSessionEntry(MindfulnessSessionWriteRequest("Breathing", time, time.plusSeconds(600)))
        val id = mindfulness.readMindfulnessSessions(from, to).single().id
        assertThat(mindfulness.readMindfulnessSession(id)?.title).isEqualTo("Breathing")
        mindfulness.updateMindfulnessSessionEntry(id, MindfulnessSessionWriteRequest("Calm", time, time.plusSeconds(900)))
        assertThat(inHealthConnect(MindfulnessSessionRecord::class).single().title).isEqualTo("Calm")

        engine.pull()
        assertThat(mindfulness.readMindfulnessSessions(from, to).map { it.id }).containsExactly(id)

        mindfulness.deleteMindfulnessSessionEntry(id)
        assertThat(inHealthConnect(MindfulnessSessionRecord::class)).isEmpty()
    }

    @Test
    fun `a sleep entry keeps its id from save to delete, and an edit reaches Health Connect`() = runTest {
        engine.pull()
        val sleep = SleepHealthReader(support)
        val entries = SleepEntryStore(support, OwnPackage)

        entries.write(SleepWriteRequest(time, time.plusSeconds(3_600)))
        val id = sleep.readSleepSessions(from, to).single().id
        entries.update(id, SleepWriteRequest(time, time.plusSeconds(1_800)))
        assertThat(inHealthConnect(SleepSessionRecord::class).single().endTime).isEqualTo(time.plusSeconds(1_800))

        engine.pull()
        assertThat(sleep.readSleepSessions(from, to).map { it.id }).containsExactly(id)

        entries.delete(id)
        assertThat(inHealthConnect(SleepSessionRecord::class)).isEmpty()
    }

    private companion object {
        const val OwnPackage = "tech.mmarca.openvitals"
    }
}
