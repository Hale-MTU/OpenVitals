package tech.mmarca.openvitals.healthconnect

import android.content.Context
import android.os.Process
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.units.Mass
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.core.performance.AppForegroundGate
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordCodec
import tech.mmarca.openvitals.data.mirror.db.MirrorTypeStateEntity
import tech.mmarca.openvitals.data.mirror.db.PushError
import tech.mmarca.openvitals.data.mirror.db.SyncState
import tech.mmarca.openvitals.data.mirror.db.copyRow
import tech.mmarca.openvitals.data.mirror.db.toRow
import tech.mmarca.openvitals.features.imports.csv.buildCsvClientRecordId

/**
 * The importers' duplicate lookup. The two importers namespace their ids differently
 * (`apple_health_` and `csv_`), and the Kotlin port added a prefix guard.
 */
class ImportedClientRecordIdLookupTest {

    private val fake = FakeHealthConnectClient().apply { setPackageName(APP_PACKAGE) }
    private val mirrorDatabase = tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase()

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        mockkStatic(Process::class)
        every { Process.myUid() } returns 10_000
        mockkObject(HealthConnectClient.Companion)
        every { HealthConnectClient.getOrCreate(any(), any()) } returns fake
    }

    @After
    fun tearDown() {
        mirrorDatabase.close()
        unmockkObject(HealthConnectClient.Companion)
        unmockkStatic(Process::class)
        unmockkStatic(Log::class)
    }

    @Test
    fun `an apple health id already in Health Connect comes back as a match`() = runBlocking {
        val id = "apple_health_weightrecord_0123456789abcdef0123456789abcdef"
        fake.insertRecords(listOf(weightWith(id)))

        val matched = manager().findMatchingImportedClientRecordIds(
            recordType = WeightRecord::class,
            start = TIME.minusSeconds(1),
            end = TIME.plusSeconds(1),
            wantedIds = setOf(id, "apple_health_weightrecord_never_written"),
        )

        assertThat(matched).containsExactly(id)
        Unit
    }

    @Test
    fun `a csv id already in Health Connect comes back as a match`() = runBlocking {
        val id = buildCsvClientRecordId(targetType = "WeightRecord", utc = TIME)
        fake.insertRecords(listOf(weightWith(id)))

        val matched = manager().findMatchingImportedClientRecordIds(
            recordType = WeightRecord::class,
            start = TIME.minusSeconds(1),
            end = TIME.plusSeconds(1),
            wantedIds = setOf(id),
        )

        assertThat(matched).containsExactly(id)
        Unit
    }

    /** An id nobody asked about is never reported, whatever its namespace. */
    @Test
    fun `an id outside the wanted set is not reported`() = runBlocking {
        fake.insertRecords(
            listOf(weightWith("apple_health_weightrecord_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")),
        )

        val matched = manager().findMatchingImportedClientRecordIds(
            recordType = WeightRecord::class,
            start = TIME.minusSeconds(1),
            end = TIME.plusSeconds(1),
            wantedIds = setOf("apple_health_weightrecord_bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"),
        )

        assertThat(matched).isEmpty()
    }

    @Test
    fun `an identical ID from a different origin is not an imported match`() = runBlocking {
        val id = "csv_synthetic_id"
        fake.setPackageName("example.other.app")
        fake.insertRecords(listOf(weightWith(id)))
        fake.setPackageName(APP_PACKAGE)

        val matched = manager().findMatchingImportedClientRecordIds(WeightRecord::class, TIME.minusSeconds(1), TIME.plusSeconds(1), setOf(id))

        assertThat(matched).isEmpty()
    }

    @Test
    fun `only successful and error-free pending imports count before and after coverage`() = runBlocking {
        val ids = setOf("pushed", "pending", "refused", "permission")
        val rows = ids.map { id ->
            MirrorRecordCodec.encode(weightWith(id)).toRow(id, id.takeIf { it == "pushed" }).copyRow(
                originPackage = APP_PACKAGE,
                syncState = if (id == "pushed") SyncState.Synced else SyncState.Pending,
                pushError = when (id) {
                    "refused" -> PushError.Refused
                    "permission" -> PushError.Permission
                    else -> null
                },
            )
        }
        mirrorDatabase.recordDao().upsert(rows)
        for (complete in listOf(false, true)) {
            mirrorDatabase.stateDao().putTypeState(MirrorTypeStateEntity(rows.first().type, null, complete))
            val matched = manager().findMatchingImportedClientRecordIds(
                WeightRecord::class, TIME.minusSeconds(1), TIME.plusSeconds(1), ids,
            )
            assertThat(matched).containsExactly("pushed", "pending")
        }
    }

    private fun manager(): HealthConnectManager {
        val context = mockk<Context>(relaxed = true)
        every { context.packageName } returns APP_PACKAGE
        val syncGate = mockk<HealthConnectSyncGate>(relaxed = true) { every { isEnabled } returns true }
        val foregroundGate = AppForegroundGate()
        return HealthConnectManager(
            context = context,
            syncGate = syncGate,
            foregroundGate = foregroundGate,
            access = HealthConnectAccess(
                context = context,
                syncGate = syncGate,
                mindfulnessGate = mockk(relaxed = true),
                foregroundGate = foregroundGate,
                writeEpoch = tech.mmarca.openvitals.core.performance.HealthDataWriteEpoch(),
                changeTime = tech.mmarca.openvitals.core.performance.HealthDataChangeTime(),
                mirrorDatabase = mirrorDatabase,
            ),
        )
    }

    private fun weightWith(clientRecordId: String) = WeightRecord(
        time = TIME,
        zoneOffset = ZoneOffset.UTC,
        weight = Mass.kilograms(78.4),
        metadata = Metadata.manualEntry(
            device = Device(type = Device.TYPE_PHONE),
            clientRecordId = clientRecordId,
        ),
    )

    private companion object {
        val TIME: Instant = Instant.parse("2026-07-01T08:12:00Z")
        const val APP_PACKAGE = "tech.mmarca.openvitals"
    }
}
