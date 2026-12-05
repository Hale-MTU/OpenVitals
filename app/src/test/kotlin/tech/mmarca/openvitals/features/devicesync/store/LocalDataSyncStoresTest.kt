package tech.mmarca.openvitals.features.devicesync.store

import android.content.Context
import android.util.Log
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.local.OpenVitalsDatabase
import tech.mmarca.openvitals.data.local.beverage.BeverageEntity
import tech.mmarca.openvitals.data.local.beverage.BeverageStore
import tech.mmarca.openvitals.data.local.food.FoodEntity
import tech.mmarca.openvitals.data.local.food.FoodNutrientEntity
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordCodec
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.toRow
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase
import tech.mmarca.openvitals.features.devicesync.protocol.SYNC_NONCE_BYTES
import tech.mmarca.openvitals.features.devicesync.protocol.SyncPipe
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRole
import tech.mmarca.openvitals.features.devicesync.protocol.SyncSession
import tech.mmarca.openvitals.features.devicesync.protocol.SyncSessionConfig
import tech.mmarca.openvitals.util.FakeSharedPreferences
import java.time.Instant
import java.time.ZoneOffset

/**
 * Drinks, foods, and what is kept beside a workout, between two phones over a real session. Real
 * time, not test time: the session's timeouts must not fire while real SQLite work runs.
 */
class LocalDataSyncStoresTest {

    private class Phone {
        val database: OpenVitalsDatabase = Room.inMemoryDatabaseBuilder(mockk<Context>(relaxed = true), OpenVitalsDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()
        val mirror: HealthMirrorDatabase = openMirrorTestDatabase()
        val beverages = BeverageStore(database.beverageDao(), mockk(relaxed = true))
        val markers = FakeSharedPreferences()
        val coMaps = FakeSharedPreferences()

        fun stores(): SyncRecordStore = CompositeSyncStore(
            listOf(
                CatalogSyncTypes.all.toSet() to CatalogSyncStore(beverages, database.foodDao()),
                ActivityExtrasSyncTypes.all.toSet() to
                    ActivityExtrasSyncStore(markers, "m_", coMaps, "c_", mirror.recordDao()),
            ),
        )

        fun close() {
            database.close()
            mirror.close()
        }
    }

    private val phoneA = Phone()
    private val phoneB = Phone()

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.d(any(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        phoneA.close()
        phoneB.close()
        unmockkStatic(Log::class)
    }

    private fun config(role: SyncRole) = SyncSessionConfig(
        role = role,
        confirmCode = { true },
        deviceName = role.name,
        supportedTypes = CatalogSyncTypes.all + ActivityExtrasSyncTypes.all,
        nonce = ByteArray(SYNC_NONCE_BYTES) { if (role == SyncRole.HOST) 0x11 else 0x22 },
        handshakeTimeoutMillis = 5_000,
        confirmTimeoutMillis = 5_000,
        batchTimeoutMillis = 5_000,
        batchSize = 3,
    )

    private suspend fun CoroutineScope.sync() {
        val (pipeA, pipeB) = SyncPipe.create()
        val reports = awaitAll(
            async { SyncSession(transport = pipeA, store = phoneA.stores(), config = config(SyncRole.HOST)).run() },
            async { SyncSession(transport = pipeB, store = phoneB.stores(), config = config(SyncRole.GUEST)).run() },
        )
        reports.forEach { check(it.completed) { "sync did not complete: ${it.abortReason}" } }
    }

    private fun drink(name: String, updated: Long, deleted: Boolean = false) = BeverageEntity(
        id = "custom-1", name = name, category = null, volumeMilliliters = 330.0, hydrationMultiplier = 1.0,
        isPreloaded = false, isDeleted = deleted, sortOrder = 0, updatedAtMillis = updated,
    )

    @Test
    fun `a newer drink edit wins both ways, and a deletion travels`() = runBlocking {
        phoneA.database.beverageDao().upsert(drink("Tea", updated = 200))
        phoneB.database.beverageDao().upsert(drink("Old tea", updated = 100))

        sync()
        assertEquals("Tea", phoneB.database.beverageDao().beverageById("custom-1")?.name)
        assertEquals("Tea", phoneA.database.beverageDao().beverageById("custom-1")?.name)

        // A replace, not Room's upsert: its fallback to an update needs Android's SQLite exception.
        phoneB.database.beverageDao().insertAll(listOf(drink("Tea", updated = 300, deleted = true)))
        sync()
        assertEquals(true, phoneA.database.beverageDao().beverageById("custom-1")?.isDeleted)
    }

    @Test
    fun `a food arrives with its nutrients, and keeps the other phone's place in the list`() = runBlocking {
        phoneA.database.foodDao().save(
            FoodEntity(id = "f1", name = "Oats", category = null, amountGrams = 40.0, sortOrder = 7, updatedAtMillis = 50),
            listOf(FoodNutrientEntity("f1", "PROTEIN", 5.0)),
        )

        sync()

        val food = phoneB.database.foodDao().activeFoods().single()
        assertEquals("Oats", food.food.name)
        assertEquals(0, food.food.sortOrder)
        assertEquals(5.0, food.nutrients.single().value, 0.0)
    }

    @Test
    fun `markers travel with the workout and are filed under the other phone's own copy of it`() = runBlocking {
        val start = Instant.parse("2026-11-02T07:00:00Z")
        fun run(id: String) = MirrorRecordCodec.encode(
            ExerciseSessionRecord(
                startTime = start, startZoneOffset = ZoneOffset.UTC,
                endTime = start.plusSeconds(1_800), endZoneOffset = ZoneOffset.UTC,
                metadata = Metadata.manualEntry(), exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                title = "Run",
            ),
        ).toRow(mirrorId = id, hcId = id)
        // Each phone holds the same workout under its own id.
        phoneA.mirror.recordDao().upsert(listOf(run("a-session")))
        phoneB.mirror.recordDao().upsert(listOf(run("b-session")))
        phoneA.markers.edit().putString("m_a-session", "marker-data").commit()

        sync()

        assertEquals("marker-data", phoneB.markers.getString("m_b-session", null))
        assertNull(phoneB.markers.getString("m_a-session", null))
    }
}
