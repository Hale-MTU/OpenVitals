package tech.mmarca.openvitals.features.devicesync.store

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tech.mmarca.openvitals.features.devicesync.protocol.SYNC_NONCE_BYTES
import tech.mmarca.openvitals.features.devicesync.protocol.SyncPipe
import tech.mmarca.openvitals.features.devicesync.protocol.SyncReport
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRole
import tech.mmarca.openvitals.features.devicesync.protocol.SyncSession
import tech.mmarca.openvitals.features.devicesync.protocol.SyncSessionConfig
import java.io.File
import kotlin.random.Random

/** Files between two phones: only what the other lacks, whole, and only to a phone that chose files. */
class FileSyncStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** A folder of files, filed by name and size, the way maps and tiles are. */
    private inner class Folder(name: String) : SyncFileKind {
        val directory: File = folder.newFolder(name)
        override val type = FileSyncTypes.OFFLINE_MAP

        override suspend fun held(): List<HeldFile> = directory.listFiles().orEmpty().filter { it.isFile }.map {
            HeldFile(file = it, identity = "${it.name}:${it.length()}", name = it.name)
        }

        override suspend fun install(received: File, name: String, meta: JsonObject): Boolean {
            received.copyTo(File(directory, name), overwrite = true)
            return true
        }
    }

    private lateinit var phoneA: Folder
    private lateinit var phoneB: Folder

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.d(any(), any<String>()) } returns 0
        phoneA = Folder("a")
        phoneB = Folder("b")
    }

    @After
    fun tearDown() = unmockkStatic(Log::class)

    private fun config(role: SyncRole, types: List<String>) = SyncSessionConfig(
        role = role,
        confirmCode = { true },
        deviceName = role.name,
        supportedTypes = types,
        nonce = ByteArray(SYNC_NONCE_BYTES) { if (role == SyncRole.HOST) 0x11 else 0x22 },
        handshakeTimeoutMillis = 5_000,
        confirmTimeoutMillis = 5_000,
        batchTimeoutMillis = 10_000,
    )

    private fun sync(typesA: List<String> = FileSyncTypes.all, typesB: List<String> = FileSyncTypes.all): List<SyncReport> =
        runBlocking {
            val (pipeA, pipeB) = SyncPipe.create()
            val incomingA = folder.newFolder()
            val incomingB = folder.newFolder()
            val storeA = FileSyncStore(listOf(phoneA), { incomingA }, inventoryWaitMillis = 2_000, pieceBytes = 1_000)
            val storeB = FileSyncStore(listOf(phoneB), { incomingB }, inventoryWaitMillis = 2_000, pieceBytes = 1_000)
            awaitAll(
                async { SyncSession(transport = pipeA, store = storeA, config = config(SyncRole.HOST, typesA)).run() },
                async { SyncSession(transport = pipeB, store = storeB, config = config(SyncRole.GUEST, typesB)).run() },
            ).onEach { assertTrue("sync did not complete: ${it.abortReason}", it.completed) }
        }

    private fun Folder.put(name: String, size: Int): ByteArray =
        Random(name.hashCode()).nextBytes(size).also { File(directory, name).writeBytes(it) }

    @Test
    fun `a file crosses whole, in pieces, both ways`() {
        val map = phoneA.put("alps.pmtiles", 4_321)
        val tile = phoneB.put("N46E007.hgt", 999)

        sync()

        assertArrayEquals(map, File(phoneB.directory, "alps.pmtiles").readBytes())
        assertArrayEquals(tile, File(phoneA.directory, "N46E007.hgt").readBytes())
    }

    @Test
    fun `a file the other phone holds does not cross`() {
        phoneA.put("alps.pmtiles", 4_321)
        File(phoneA.directory, "alps.pmtiles").copyTo(File(phoneB.directory, "alps.pmtiles"))

        val reports = sync()

        assertEquals(0, reports.sumOf { report -> report.typeSummaries.filter { it.recordType == FileSyncTypes.OFFLINE_MAP }.sumOf { it.received } })
    }

    @Test
    fun `a phone that did not choose files is sent none`() {
        phoneA.put("alps.pmtiles", 4_321)

        sync(typesB = emptyList())

        assertEquals(0, phoneB.directory.listFiles().orEmpty().size)
    }
}
