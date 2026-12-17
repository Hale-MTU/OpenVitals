package tech.mmarca.openvitals.features.devicesync.store

import android.util.Log
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.local.OpenVitalsDatabase
import tech.mmarca.openvitals.data.local.beverage.BeverageEntity
import tech.mmarca.openvitals.data.local.beverage.BeverageStore
import tech.mmarca.openvitals.data.local.beverage.BeverageWithNutrients
import tech.mmarca.openvitals.data.local.food.FoodEntity
import tech.mmarca.openvitals.data.local.food.FoodNutrientEntity
import tech.mmarca.openvitals.data.local.openOpenVitalsTestDatabase
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordCodec
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.toRow
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase
import tech.mmarca.openvitals.data.repository.encodeActivityMarkers
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.data.repository.SleepNoteRepositoryImpl
import tech.mmarca.openvitals.domain.model.CustomHydrationDrink
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.features.devicesync.protocol.SYNC_NONCE_BYTES
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncPipe
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRole
import tech.mmarca.openvitals.features.devicesync.protocol.SyncSession
import tech.mmarca.openvitals.features.devicesync.protocol.SyncSessionConfig
import tech.mmarca.openvitals.util.FakeSharedPreferences
import java.time.Instant
import java.time.ZoneOffset

/**
 * Drinks, foods, what is kept beside a workout, and sleep notes, between two phones over a real session. Real
 * time, not test time: the session's timeouts must not fire while real SQLite work runs.
 */
class LocalDataSyncStoresTest {

    private class Phone {
        val database: OpenVitalsDatabase = openOpenVitalsTestDatabase()
        val mirror: HealthMirrorDatabase = openMirrorTestDatabase()
        val beverages = BeverageStore(database.beverageDao(), mockk(relaxed = true))
        val markers = FakeSharedPreferences()
        val coMaps = FakeSharedPreferences()
        val sleepNotes = SleepNoteRepositoryImpl(database.sleepNoteDao())

        fun stores(): SyncRecordStore = CompositeSyncStore(
            listOf(
                CatalogSyncTypes.all.toSet() to CatalogSyncStore(beverages, database.foodDao()),
                ActivityExtrasSyncTypes.all.toSet() to
                    ActivityExtrasSyncStore(markers, "m_", coMaps, "c_", mirror.recordDao()),
                SleepNoteSyncTypes.all.toSet() to SleepNoteSyncStore(sleepNotes, Instant.EPOCH, Instant.parse("2030-01-01T00:00:00Z")),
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
        supportedTypes = CatalogSyncTypes.all + ActivityExtrasSyncTypes.all + SleepNoteSyncTypes.all,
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

    private fun drink(name: String, updated: Long, deleted: Boolean = false) = BeverageWithNutrients(
        BeverageEntity(
            id = "custom-1", name = name, category = null, volumeMilliliters = 330.0, hydrationMultiplier = 1.0,
            isPreloaded = false, isDeleted = deleted, sortOrder = 0, updatedAtMillis = updated,
        ),
        nutrients = emptyList(),
    )

    @Test
    fun `a newer drink edit wins both ways, and a deletion travels`() = runBlocking {
        phoneA.database.beverageDao().save(drink("Tea", updated = 200))
        phoneB.database.beverageDao().save(drink("Old tea", updated = 100))

        sync()
        assertEquals("Tea", phoneB.database.beverageDao().beverageById("custom-1")?.name)
        assertEquals("Tea", phoneA.database.beverageDao().beverageById("custom-1")?.name)

        phoneB.database.beverageDao().save(drink("Tea", updated = 300, deleted = true))
        sync()
        assertEquals(true, phoneA.database.beverageDao().beverageById("custom-1")?.isDeleted)
    }

    @Test
    fun `a sleep note crosses to the other phone, and its removal follows`() = runBlocking {
        val bedtime = Instant.parse("2026-12-10T22:30:00Z")
        val wake = Instant.parse("2026-12-11T06:45:00Z")
        phoneA.sleepNotes.save(bedtime, wake, "late coffee", Instant.parse("2026-12-11T08:00:00Z"))

        sync()
        assertEquals("late coffee", phoneB.sleepNotes.notesBetween(bedtime, wake).single().text)

        phoneB.sleepNotes.save(bedtime, wake, "", Instant.parse("2026-12-11T09:00:00Z"))
        sync()
        assertEquals(emptyList<Any>(), phoneA.sleepNotes.notesBetween(bedtime, wake))
    }

    @Test
    fun `a drink arrives with every nutrient it has`() = runBlocking {
        val drink = CustomHydrationDrink(
            id = "vitamin-water",
            name = "Vitamin water",
            volumeMilliliters = 500.0,
            nutrientValues = NutritionNutrient.entries.mapIndexed { index, nutrient -> nutrient to (index + 1) * 0.25 }.toMap(),
        )
        phoneA.beverages.save(drink)

        sync()

        assertEquals(drink, phoneB.beverages.beverages().single { it.id == "vitamin-water" })
    }

    @Test
    fun `a phone on 2_19_0 still gets the eleven nutrients it knows, and its drinks bring them`() = runBlocking {
        val store = CatalogSyncStore(phoneA.beverages, phoneA.database.foodDao())
        phoneA.beverages.save(
            CustomHydrationDrink(
                id = "mate",
                name = "Mate",
                volumeMilliliters = 300.0,
                nutrientValues = mapOf(NutritionNutrient.CAFFEINE to 0.08, NutritionNutrient.VITAMIN_C to 0.01),
            ),
        )

        val sent = store.readItemChunks(setOf(CatalogSyncTypes.BEVERAGE), chunkSize = 100).toList().flatten()
            .map { Json.parseToJsonElement(it.payload.decodeToString()).jsonObject }
            .single { it["id"]?.jsonPrimitive?.content == "mate" }
        assertEquals(0.08, sent.getValue("caffeine").jsonPrimitive.double, 0.0)
        assertEquals(0.01, sent.getValue("nutrients").jsonObject.getValue("VITAMIN_C").jsonPrimitive.double, 0.0)

        val legacyPayload = """{"id":"cola","name":"Cola","category":"SODA","volume":330.0,"multiplier":1.0,""" +
            """"preloaded":false,"deleted":false,"updated":10,"energy":139.0,"sugar":35.0,"caffeine":0.032,"protein":null}"""
        store.writeItems(
            listOf(SyncItem("catalog|beverage:cola|10", CatalogSyncTypes.BEVERAGE, legacyPayload.encodeToByteArray())),
        )

        assertEquals(
            mapOf(NutritionNutrient.ENERGY to 139.0, NutritionNutrient.SUGAR to 35.0, NutritionNutrient.CAFFEINE to 0.032),
            phoneA.beverages.beverages().single { it.id == "cola" }.nutrientValues,
        )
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
                metadata = Metadata.manualEntry(clientRecordId = "$id-client"),
                exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                title = "Run",
            ),
        ).toRow(mirrorId = id, hcId = id)
        // Each phone holds the same workout under its own id.
        phoneA.mirror.recordDao().upsert(listOf(run("a-session")))
        phoneB.mirror.recordDao().upsert(listOf(run("b-session")))
        val marker = ActivityRecordingMarker(
            id = "marker", time = start, latitude = 0.1, longitude = 0.2, altitudeMeters = null,
            name = "Synthetic", photoId = "12345678-1234-1234-1234-123456789abc",
        )
        phoneA.markers.edit().putString("m_a-session-client", listOf(marker).encodeActivityMarkers()).commit()

        sync()

        assertEquals(listOf(marker.copy(photoId = null)).encodeActivityMarkers(), phoneB.markers.getString("m_b-session", null))
        assertNull(phoneB.markers.getString("m_a-session-client", null))
    }
}
