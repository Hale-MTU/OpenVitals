package tech.mmarca.openvitals.data.mirror.sync

import android.util.Log
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.time.TimeRangeFilter
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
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
import tech.mmarca.openvitals.data.mirror.db.MirrorTombstoneEntity
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase
import tech.mmarca.openvitals.data.mirror.read.MirrorHealthConnectClient
import tech.mmarca.openvitals.healthconnect.AggregatingFakeHealthConnectClient
import tech.mmarca.openvitals.healthconnect.HcFixture
import tech.mmarca.openvitals.healthconnect.HealthConnectCallCounters
import tech.mmarca.openvitals.healthconnect.HealthConnectDiagnostics
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import java.time.Instant
import kotlin.reflect.KClass

class MirrorPullEngineTest {

    private val database = openMirrorTestDatabase()
    private val fake = FakeHealthConnectClient()
    private val source = AggregatingFakeHealthConnectClient(fake, platformTimeRange = true)
    private val access = MirrorTestAccess()
    private val mirror = MirrorHealthConnectClient(source, database.recordDao(), database.stateDao())

    /** Wired as the app wires it: the readers' client is the copy, the pull reads [healthConnect]. */
    private fun engine(
        budget: Int = 10_000,
        healthConnect: androidx.health.connect.client.HealthConnectClient = source,
        nowMillis: () -> Long = System::currentTimeMillis,
        access: MirrorAccess = this.access,
    ) = MirrorPullEngine(
        database = database,
        support = HealthConnectReaderSupport(
            clientProvider = { mirror },
            sourceProvider = { healthConnect },
            localFirst = true,
            diagnostics = mockk<HealthConnectDiagnostics> { every { summary() } returns "test" },
            rateLimitMessage = { "rate limited" },
            nowMillis = nowMillis,
            pacingGapMillis = 0L,
        ),
        access = access,
        nowMillis = nowMillis,
        windowBudget = budget,
    )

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

    private suspend fun seed(records: List<Record>) {
        records.groupBy { it.metadata.dataOrigin.packageName }.forEach { (writer, written) ->
            fake.setPackageName(writer)
            fake.insertRecords(written)
        }
    }

    private suspend fun <T : Record> everything(client: androidx.health.connect.client.HealthConnectClient, type: KClass<T>): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val page = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.after(Instant.EPOCH), pageToken = token))
            out += page.records
            token = page.pageToken
        } while (token != null)
        return out
    }

    private suspend fun copied(type: MirrorRecordType): List<String> =
        database.recordDao().pageAscending(type.code, Long.MIN_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, 0, 100_000)
            .map { it.mirrorId }

    private suspend fun assertCopyMatchesSource() {
        for (type in MirrorRecordType.entries) {
            val state = database.stateDao().typeState(type.code)
            assertWithMessage("${type.name} complete").that(state?.complete).isTrue()
            assertWithMessage(type.name)
                .that(everything(mirror, type.recordClass))
                .containsExactlyElementsIn(everything(source, type.recordClass))
        }
    }

    private fun ownedWeight(id: String, time: String, origin: String = MirrorSampleRecords.WatchPackage) =
        MirrorSampleRecords.weight(
            time = Instant.parse(time),
            metadata = MirrorSampleRecords.metadata(clientRecordId = id, origin = origin),
        )

    @Test
    fun `a pull copies the whole real export, every type`() = runTest {
        seed(HcFixture.allRecords())

        val result = engine().pull()

        assertThat(result).isInstanceOf(MirrorPullResult.Pulled::class.java)
        assertThat((result as MirrorPullResult.Pulled).backfillComplete).isTrue()
        assertCopyMatchesSource()
    }

    @Test
    fun `a small budget copies the newest days of every type first and goes on next pull`() = runTest {
        seed(
            listOf(
                ownedWeight("recent", Instant.now().minusSeconds(3_600).toString()),
                ownedWeight("year-old", Instant.now().minusSeconds(400L * 24 * 3_600).toString()),
            ),
        )
        val engine = engine(budget = MirrorRecordType.entries.size)

        val first = engine.pull() as MirrorPullResult.Pulled

        assertThat(first.backfillComplete).isFalse()
        assertThat(copied(MirrorRecordType.Weight)).hasSize(1)
        while (!(engine.pull() as MirrorPullResult.Pulled).backfillComplete) Unit
        assertCopyMatchesSource()
    }

    @Test
    fun `records written, changed and deleted after the copy reach it through the change log`() = runTest {
        seed(listOf(ownedWeight("a", "2026-01-01T08:00:00Z"), ownedWeight("b", "2026-01-02T08:00:00Z")))
        val engine = engine()
        engine.pull()
        val b = everything(source, WeightRecord::class).first { it.metadata.clientRecordId == "b" }

        seed(listOf(ownedWeight("c", "2026-01-03T08:00:00Z")))
        fake.deleteRecords(WeightRecord::class, listOf(b.metadata.id), emptyList())
        val result = engine.pull() as MirrorPullResult.Pulled

        assertThat(result.changesApplied).isAtLeast(2)
        assertCopyMatchesSource()
        assertThat(copied(MirrorRecordType.Weight)).doesNotContain(b.metadata.id)
    }

    @Test
    fun `a record deleted and written again under its client id between two pulls stays in the copy`() = runTest {
        seed(listOf(ownedWeight("night", "2026-01-01T08:00:00Z"), ownedWeight("gone", "2026-01-02T08:00:00Z")))
        // Health Connect's page: the records written that are still there, then every id deleted, with no order between them.
        val rewritten = mutableListOf<Record>()
        val deleted = mutableListOf<String>()
        val platform = object : androidx.health.connect.client.HealthConnectClient by source {
            override suspend fun getChanges(changesToken: String) = source.getChanges(changesToken).let { page ->
                ChangesResponse(
                    changes = rewritten.map { UpsertionChange(it) } + deleted.map { DeletionChange(it) },
                    nextChangesToken = page.nextChangesToken,
                    hasMore = page.hasMore,
                    changesTokenExpired = page.changesTokenExpired,
                ).also { rewritten.clear(); deleted.clear() }
            }
        }
        val engine = engine(healthConnect = platform)
        engine.pull()
        val (night, gone) = everything(source, WeightRecord::class).sortedBy { it.time }

        rewritten += night
        deleted += listOf(night.metadata.id, gone.metadata.id)
        engine.pull()

        assertThat(copied(MirrorRecordType.Weight)).containsExactly(night.metadata.id)
    }

    @Test
    fun `an expired token copies the group again, and a record deleted meanwhile leaves the copy`() = runTest {
        seed(listOf(ownedWeight("a", "2026-01-01T08:00:00Z"), ownedWeight("b", "2026-01-02T08:00:00Z")))
        val engine = engine()
        engine.pull()
        val a = everything(source, WeightRecord::class).first { it.metadata.clientRecordId == "a" }
        fake.deleteRecords(WeightRecord::class, listOf(a.metadata.id), emptyList())
        database.stateDao().changeTokens().forEach { fake.expireToken(it.token) }

        engine.pull()

        assertCopyMatchesSource()
        assertThat(copied(MirrorRecordType.Weight)).doesNotContain(a.metadata.id)
    }

    @Test
    fun `a grant taken back removes other apps' records of that type and keeps this app's own`() = runTest {
        seed(
            listOf(
                ownedWeight("theirs", "2026-01-01T08:00:00Z"),
                ownedWeight("ours", "2026-01-02T08:00:00Z", origin = access.ownPackage),
                MirrorSampleRecords.steps(metadata = MirrorSampleRecords.metadata(clientRecordId = "s")),
            ),
        )
        val engine = engine()
        engine.pull()

        access.readable = MirrorRecordType.entries.toSet() - MirrorRecordType.Weight
        engine.pull()

        val left = database.recordDao().pageAscending(MirrorRecordType.Weight.code, Long.MIN_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, 0, 100)
        assertThat(left.map { it.originPackage }).containsExactly(access.ownPackage)
        assertThat(database.stateDao().typeState(MirrorRecordType.Weight.code)).isNull()
        assertThat(copied(MirrorRecordType.Steps)).hasSize(1)
    }

    @Test
    fun `a grant given later copies that type`() = runTest {
        seed(listOf(ownedWeight("a", "2026-01-01T08:00:00Z")))
        access.readable = MirrorRecordType.entries.toSet() - MirrorRecordType.Weight
        val engine = engine()
        engine.pull()
        assertThat(copied(MirrorRecordType.Weight)).isEmpty()

        access.readable = MirrorRecordType.entries.toSet()
        engine.pull()

        assertCopyMatchesSource()
    }

    @Test
    fun `nothing is read while paused or while only this app's records would be seen`() = runTest {
        seed(listOf(ownedWeight("a", "2026-01-01T08:00:00Z")))

        access.enabled = false
        assertThat(engine().pull()).isEqualTo(MirrorPullResult.Skipped(MirrorPullResult.Skipped.Reason.Paused))
        access.enabled = true
        access.otherApps = false
        assertThat(engine().pull()).isEqualTo(MirrorPullResult.Skipped(MirrorPullResult.Skipped.Reason.OtherAppsHidden))

        assertThat(database.recordDao().count()).isEqualTo(0)
        assertThat(database.stateDao().changeTokens()).isEmpty()
    }

    @Test
    fun `nothing is read while Health Connect is refusing`() = runTest {
        HealthConnectRateLimitBackoff.markRateLimited(
            cause = IllegalStateException("rate limited"),
            messageForRetryAfter = { "rate limited" },
        )

        assertThat(engine().pull()).isEqualTo(MirrorPullResult.Skipped(MirrorPullResult.Skipped.Reason.RateLimited))
    }

    @Test
    fun `a refusal during a pull arms the one backoff, is counted, and is tried once more after it`() = runTest {
        val refusing = mockk<androidx.health.connect.client.HealthConnectClient>()
        var calls = 0
        io.mockk.coEvery { refusing.getChangesToken(any()) } answers {
            calls++
            throw IllegalStateException("Quota has been exceeded")
        }
        val before = HealthConnectCallCounters.snapshot()

        val result = engine(healthConnect = refusing, nowMillis = { testScheduler.currentTime }).pull()

        assertThat(result).isInstanceOf(MirrorPullResult.Stopped::class.java)
        assertThat((result as MirrorPullResult.Stopped).rateLimited).isTrue()
        // Before, the pull's calls ran as the copy's own attempt: no permit, no tally, no backoff.
        assertThat(HealthConnectRateLimitBackoff.remainingMillis(testScheduler.currentTime)).isGreaterThan(0L)
        assertThat(calls).isEqualTo(2)
        val counted = HealthConnectCallCounters.deltaSince(before).counts.values
        assertThat(counted.sumOf { it.rateLimited }).isEqualTo(2)
    }

    @Test
    fun `the copy of a step is a local copy, the same records Health Connect holds`() = runTest {
        seed(listOf(MirrorSampleRecords.steps(metadata = MirrorSampleRecords.metadata(clientRecordId = "s"))))

        engine().pull()

        assertThat(everything(mirror, StepsRecord::class)).isEqualTo(everything(source, StepsRecord::class))
    }

    @Test
    fun `a reset forgets the copy and the next pull fills it again`() = runTest {
        seed(listOf(ownedWeight("a", "2026-01-01T08:00:00Z")))
        val engine = engine()
        engine.pull()
        assertThat(engine.historyComplete()).isTrue()

        engine.reset()

        assertThat(database.recordDao().count()).isEqualTo(0)
        assertThat(database.stateDao().changeTokens()).isEmpty()
        assertThat(engine.lastPullMillis()).isNull()
        engine.pull()
        assertCopyMatchesSource()
    }

    @Test
    fun `a medical pull Health Connect refuses leaves the records' pull standing`() = runTest {
        seed(listOf(ownedWeight("a", "2026-01-01T08:00:00Z")))
        val refusing = object : tech.mmarca.openvitals.healthconnect.MedicalRecordsClient by
            tech.mmarca.openvitals.healthconnect.FakeMedicalRecordsClient() {
            override suspend fun dataSources(packageNames: List<String>) =
                throw SecurityException("Caller doesn't have permission to read or write medical data")
        }
        val support = HealthConnectReaderSupport(
            clientProvider = { source },
            diagnostics = mockk<HealthConnectDiagnostics> { every { summary() } returns "test" },
            rateLimitMessage = { "rate limited" },
            pacingGapMillis = 0L,
        )
        val engine = MirrorPullEngine(
            database, support, access, windowBudget = 10_000, medical = MirrorMedicalPull(database, support, refusing, access),
        )

        val result = engine.pull() as MirrorPullResult.Pulled

        assertThat(result.medicalFailure).isInstanceOf(SecurityException::class.java)
        assertThat(result.backfillComplete).isTrue()
        assertThat(engine.lastPullMillis()).isNotNull()
        assertCopyMatchesSource()
    }

    /**
     * Health Connect as it is for an app off screen, or without the route grant: another app's
     * workout comes with its route held back, from a read and from the change log alike.
     */
    private inner class RouteHoldingClient : androidx.health.connect.client.HealthConnectClient by source {
        private fun <T : Record> seen(record: T): T {
            if (access.routes || record !is ExerciseSessionRecord) return record
            @Suppress("UNCHECKED_CAST")
            return MirrorSampleRecords.exerciseSession(ExerciseRouteResult.ConsentRequired(), record.metadata) as T
        }

        var sessionReads = 0

        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> {
            if (request.recordType == ExerciseSessionRecord::class) sessionReads++
            val response = source.readRecords(request)
            return HealthRecordInternals.readRecordsResponse(response.records.map(::seen), response.pageToken)
        }

        override suspend fun getChanges(changesToken: String): ChangesResponse {
            val response = source.getChanges(changesToken)
            val changes = response.changes.map { if (it is UpsertionChange) UpsertionChange(seen(it.record)) else it }
            return ChangesResponse(changes, response.nextChangesToken, response.hasMore, response.changesTokenExpired)
        }
    }

    private fun walk(id: String) =
        MirrorSampleRecords.exerciseSession(metadata = MirrorSampleRecords.metadata(clientRecordId = id))

    private suspend fun copiedRoutes() = everything(mirror, ExerciseSessionRecord::class).map { it.exerciseRouteResult }

    @Test
    fun `a workout pulled in the background gets its route at the next pull on screen`() = runTest {
        val healthConnect = RouteHoldingClient()
        val engine = engine(healthConnect = healthConnect)
        engine.pull()
        access.routes = false
        seed(listOf(walk("walk")))
        engine.pull()
        assertThat(copiedRoutes().single()).isInstanceOf(ExerciseRouteResult.ConsentRequired::class.java)

        access.routes = true
        val result = engine.pull() as MirrorPullResult.Pulled

        assertThat(result.routesRead).isEqualTo(1)
        assertCopyMatchesSource()
    }

    @Test
    fun `a copy made before held back routes were noted gets them too`() = runTest {
        access.routes = false
        seed(listOf(walk("walk")))
        val engine = engine(healthConnect = RouteHoldingClient())
        engine.pull()
        database.stateDao().deleteMeta("routes_withheld_from")

        access.routes = true

        assertThat((engine.pull() as MirrorPullResult.Pulled).routesRead).isEqualTo(1)
        assertThat(copiedRoutes().single()).isInstanceOf(ExerciseRouteResult.Data::class.java)
    }

    @Test
    fun `with every route read, a pull asks for no workout again`() = runTest {
        seed(listOf(walk("walk")))
        val healthConnect = RouteHoldingClient()
        val engine = engine(healthConnect = healthConnect)
        engine.pull()
        engine.pull()
        val before = healthConnect.sessionReads

        assertThat((engine.pull() as MirrorPullResult.Pulled).routesRead).isEqualTo(0)

        assertThat(healthConnect.sessionReads).isEqualTo(before)
    }

    @Test
    fun `a route still held back is asked for again at the next pull`() = runTest {
        access.routes = false
        seed(listOf(walk("walk")))
        val healthConnect = RouteHoldingClient()
        // The app left the screen between the check and the read.
        val leaving = object : MirrorAccess by access {
            override suspend fun readsOtherAppsRoutesNow() = true
        }
        engine(healthConnect = healthConnect, access = leaving).pull()
        assertThat(copiedRoutes().single()).isInstanceOf(ExerciseRouteResult.ConsentRequired::class.java)

        access.routes = true
        engine(healthConnect = healthConnect).pull()

        assertCopyMatchesSource()
    }

    /** Health Connect after its own "Import data": [imported] records are there, and the change log does not name them. */
    private inner class ImportingClient : androidx.health.connect.client.HealthConnectClient by source {
        val imported = mutableSetOf<String>()
        var reads = 0
        var refuses = false

        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> {
            reads++
            if (refuses) throw IllegalStateException("Quota has been exceeded")
            return source.readRecords(request)
        }

        override suspend fun getChanges(changesToken: String): ChangesResponse {
            val response = source.getChanges(changesToken)
            val named = response.changes.filterNot { it is UpsertionChange && it.record.metadata.id in imported }
            return ChangesResponse(named, response.nextChangesToken, response.hasMore, response.changesTokenExpired)
        }

        suspend fun import(records: List<Record>) {
            val before = ids()
            seed(records)
            imported += ids() - before
        }

        private suspend fun ids() =
            MirrorRecordType.entries.flatMap { everything(source, it.recordClass) }.map { it.metadata.id }.toSet()
    }

    private fun weightDaysAgo(id: String, days: Long) =
        ownedWeight(id, Instant.now().minusSeconds(days * 24 * 3_600).toString())

    /** Pulls until the check has nothing left to do in this round. */
    private suspend fun settle(engine: MirrorPullEngine, healthConnect: ImportingClient) {
        do {
            val before = healthConnect.reads
            engine.pull()
        } while (healthConnect.reads > before)
    }

    @Test
    fun `records the change log never named are found the next day, the old ones with the recent`() = runTest {
        var now = System.currentTimeMillis()
        val healthConnect = ImportingClient()
        healthConnect.seedHeld()
        val engine = engine(healthConnect = healthConnect, nowMillis = { now + testScheduler.currentTime })
        settle(engine, healthConnect)

        healthConnect.import(listOf(weightDaysAgo("recent", 3), weightDaysAgo("old", 900)))
        engine.pull()
        assertThat(copied(MirrorRecordType.Weight)).hasSize(1)

        now += OneDay
        settle(engine, healthConnect)

        assertThat(copied(MirrorRecordType.Weight)).hasSize(3)
        assertCopyMatchesSource()
    }

    private suspend fun ImportingClient.seedHeld() = seed(listOf(weightDaysAgo("held", 10)))

    @Test
    fun `old records alone are found by the month's whole round`() = runTest {
        var now = System.currentTimeMillis()
        val healthConnect = ImportingClient()
        healthConnect.seedHeld()
        val engine = engine(healthConnect = healthConnect, nowMillis = { now + testScheduler.currentTime })
        settle(engine, healthConnect)
        healthConnect.import(listOf(weightDaysAgo("old", 900)))

        now += OneDay
        settle(engine, healthConnect)
        assertThat(copied(MirrorRecordType.Weight)).hasSize(1)
        now += 30 * OneDay
        settle(engine, healthConnect)

        assertCopyMatchesSource()
    }

    @Test
    fun `a copy that lacks records asks for another pull at once, a whole one does not`() = runTest {
        var now = System.currentTimeMillis()
        val healthConnect = ImportingClient()
        healthConnect.seedHeld()
        val engine = engine(budget = MirrorRecordType.entries.size, healthConnect = healthConnect, nowMillis = { now + testScheduler.currentTime })
        settle(engine, healthConnect)
        assertThat((engine.pull() as MirrorPullResult.Pulled).checkGoesOn).isFalse()

        healthConnect.import(listOf(MirrorSampleRecords.steps(metadata = MirrorSampleRecords.metadata(clientRecordId = "s")), weightDaysAgo("recent", 3)))
        now += OneDay
        val result = engine.pull() as MirrorPullResult.Pulled

        assertThat(result.recordsFound).isAtLeast(1)
        assertThat(result.checkGoesOn).isTrue()
    }

    @Test
    fun `a copy just made whole is not read again the same day, an older one is looked through`() = runTest {
        val healthConnect = ImportingClient()
        healthConnect.seedHeld()
        val engine = engine(healthConnect = healthConnect)
        engine.pull()
        val before = healthConnect.reads
        engine.pull()
        assertThat(healthConnect.reads).isEqualTo(before)

        // A copy made whole before the check came: the app updated on a phone with records imported.
        listOf("check_round", "check_started_millis", "check_whole_started_millis").forEach { database.stateDao().deleteMeta(it) }
        healthConnect.import(listOf(weightDaysAgo("old", 900)))
        settle(engine, healthConnect)

        assertCopyMatchesSource()
    }

    @Test
    fun `a check only adds, and leaves out what the app deleted`() = runTest {
        var now = System.currentTimeMillis()
        val healthConnect = ImportingClient()
        healthConnect.seedHeld()
        seed(listOf(weightDaysAgo("deleted here", 5)))
        val engine = engine(healthConnect = healthConnect, nowMillis = { now + testScheduler.currentTime })
        settle(engine, healthConnect)
        val (held, deleted) = everything(source, WeightRecord::class).sortedBy { it.time }.map { it.metadata.id }
        // Out of reach without the history grant, so a read no longer returns it; the log names no deletion.
        val blind = object : androidx.health.connect.client.HealthConnectClient by healthConnect {
            override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> {
                val page = healthConnect.readRecords(request)
                return HealthRecordInternals.readRecordsResponse(page.records.filterNot { it.metadata.id == held }, page.pageToken)
            }
        }
        database.recordDao().deleteByHcIds(listOf(deleted))
        database.outboxDao().addTombstones(
            listOf(MirrorTombstoneEntity(type = MirrorRecordType.Weight.code, hcId = deleted, clientRecordId = null, createdMillis = now)),
        )

        now += 8 * OneDay
        repeat(5) { engine(healthConnect = blind, nowMillis = { now + testScheduler.currentTime }).pull() }

        assertThat(copied(MirrorRecordType.Weight)).containsExactly(held)
    }

    @Test
    fun `a check Health Connect refuses leaves the pull standing and goes on from its place`() = runTest {
        var now = System.currentTimeMillis()
        val healthConnect = ImportingClient()
        healthConnect.seedHeld()
        val engine = engine(healthConnect = healthConnect, nowMillis = { now + testScheduler.currentTime })
        settle(engine, healthConnect)
        healthConnect.import(listOf(weightDaysAgo("recent", 3)))
        now += OneDay

        healthConnect.refuses = true
        assertThat(engine.pull()).isInstanceOf(MirrorPullResult.Pulled::class.java)
        healthConnect.refuses = false
        HealthConnectRateLimitBackoff.resetForTest()
        settle(engine, healthConnect)

        assertCopyMatchesSource()
    }

    private companion object {
        const val OneDay = 24L * 60 * 60 * 1000
    }
}
