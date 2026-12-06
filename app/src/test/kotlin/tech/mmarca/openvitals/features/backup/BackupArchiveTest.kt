package tech.mmarca.openvitals.features.backup

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tech.mmarca.openvitals.features.devicesync.DeviceSyncCategory
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore
import tech.mmarca.openvitals.features.devicesync.store.CompositeSyncStore
import tech.mmarca.openvitals.features.devicesync.store.FileSyncStore
import tech.mmarca.openvitals.features.devicesync.store.FileSyncTypes
import tech.mmarca.openvitals.features.devicesync.store.HeldFile
import tech.mmarca.openvitals.features.devicesync.store.SyncFileKind

/** A backup out and back in: a restore merges, twice adds nothing, and a file counts once. */
class BackupArchiveTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.d(any(), any<String>()) } returns 0
    }

    @After
    fun tearDown() = unmockkStatic(Log::class)

    /** A phone's records, keyed like the real stores key them. [refuse] is a write that fails. */
    private class Phone(initial: Iterable<SyncItem> = emptyList(), private val refuse: Set<String> = emptySet()) : SyncRecordStore {
        val byKey = linkedMapOf<String, SyncItem>().apply { initial.forEach { put(it.key, it) } }
        val writes = mutableListOf<String>()

        override fun readKeys(types: Set<String>): Flow<String> = flow {
            byKey.values.filter { it.recordType in types }.forEach { emit(it.key) }
        }

        override fun readItemChunks(types: Set<String>, chunkSize: Int): Flow<List<SyncItem>> = flow {
            byKey.values.filter { it.recordType in types }.chunked(2).forEach { emit(it) }
        }

        override suspend fun writeItems(items: List<SyncItem>): Set<String> {
            val landed = items.filter { it.key !in refuse }
            landed.forEach { byKey[it.key] = it }
            writes += landed.map { it.key }
            return landed.map { it.key }.toSet()
        }
    }

    /** A folder of files, filed by name and size, the way maps and tiles are. */
    private inner class Maps(name: String) : SyncFileKind {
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

    private fun item(key: String, type: String = Steps) = SyncItem(key = key, recordType = type, payload = "p-$key".toByteArray())

    private val manifest = BackupManifest(createdAtMillis = 1L, appVersionName = "test", appVersionCode = 1, recordTypes = emptyList())

    private suspend fun backupOf(store: SyncRecordStore, types: Set<String>, files: FileSyncStore? = null): Pair<ByteArray, Map<String, Int>> {
        val out = ByteArrayOutputStream()
        val counts = exportBackup(store, files, types, BackupWriter(out, Password, manifest, kdfRounds = 1_000))
        return out.toByteArray() to counts
    }

    private fun open(bytes: ByteArray) = BackupReader.open(ByteArrayInputStream(bytes), Password)

    @Test
    fun `a restore adds what the phone lacks and leaves what it has`() = runTest {
        val old = Phone(listOf(item("a"), item("b"), item("c"), item("m", Medication)))
        val (bytes, counts) = backupOf(old, Types)
        assertEquals(mapOf(Steps to 3, Medication to 1), counts)

        val new = Phone(listOf(item("b"), item("own")))
        val tallies = restoreBackup(open(bytes), new, Types, rewriteExisting = false)

        assertEquals(BackupTypeTally(added = 2, alreadyHere = 1), tallies[Steps])
        assertEquals(BackupTypeTally(added = 1), tallies[Medication])
        assertEquals(setOf("a", "b", "c", "m", "own"), new.byKey.keys)
        assertEquals(listOf("a", "c", "m"), new.writes)
    }

    @Test
    fun `restoring the same backup twice adds nothing twice`() = runTest {
        val (bytes, _) = backupOf(Phone(listOf(item("a"), item("b"))), Types)
        val phone = Phone()
        restoreBackup(open(bytes), phone, Types, rewriteExisting = false)
        val second = restoreBackup(open(bytes), phone, Types, rewriteExisting = false)

        assertEquals(BackupTypeTally(alreadyHere = 2), second[Steps])
        assertEquals(listOf("a", "b"), phone.writes)
    }

    @Test
    fun `overwrite writes what the phone already has`() = runTest {
        val (bytes, _) = backupOf(Phone(listOf(item("a"), item("b"))), Types)
        val phone = Phone(listOf(item("a")))
        val tallies = restoreBackup(open(bytes), phone, Types, rewriteExisting = true)

        assertEquals(BackupTypeTally(added = 2), tallies[Steps])
        assertEquals(listOf("a", "b"), phone.writes)
    }

    @Test
    fun `a type this phone cannot take and a write that fails are not restored, and say so`() = runTest {
        val (bytes, _) = backupOf(Phone(listOf(item("a"), item("b"), item("m", Medication))), Types)
        val phone = Phone(refuse = setOf("b"))
        val tallies = restoreBackup(open(bytes), phone, setOf(Steps), rewriteExisting = false)

        assertEquals(BackupTypeTally(added = 1, notRestored = 1), tallies[Steps])
        assertEquals(BackupTypeTally(notRestored = 1), tallies[Medication])
        assertEquals(setOf("a"), phone.byKey.keys)
    }

    @Test
    fun `reading a backup's contents writes nothing and reports progress`() = runTest {
        val (bytes, _) = backupOf(Phone(listOf(item("a"), item("b"), item("c"))), Types)
        val seen = mutableListOf<Int>()
        val contents = readBackupContents(open(bytes)) { seen += it }

        assertEquals(mapOf(Steps to 3), contents.countsByType)
        assertEquals(listOf(2, 3), seen)
    }

    @Test
    fun `a damaged backup fails the reading pass before a restore could start`() = runTest {
        val (bytes, _) = backupOf(Phone(listOf(item("a"), item("b"), item("c"))), Types)
        val failure = runCatching { readBackupContents(open(bytes.copyOf(bytes.size - 30))) }.exceptionOrNull()
        assertEquals(BackupFailure.DAMAGED, (failure as BackupFormatException).failure)
    }

    @Test
    fun `a file goes in whole, counts once, and comes back the same`() = runTest {
        val oldMaps = Maps("old")
        // Several pieces: a piece is 180 KB.
        val map = Random(7).nextBytes(400_000)
        File(oldMaps.directory, "region.map").writeBytes(map)
        val oldFiles = FileSyncStore(listOf(oldMaps), { folder.newFolder("old-incoming") })
        val old = CompositeSyncStore(listOf(FileSyncTypes.all.toSet() to oldFiles, Types to Phone(listOf(item("a")))))
        val all = Types + FileSyncTypes.all

        val (bytes, counts) = backupOf(old, all, oldFiles)
        assertEquals(mapOf(FileSyncTypes.OFFLINE_MAP to 1, Steps to 1), counts)
        assertEquals(counts, readBackupContents(open(bytes)).countsByType)

        val newMaps = Maps("new")
        val incoming = folder.newFolder("new-incoming")
        val new = CompositeSyncStore(listOf(FileSyncTypes.all.toSet() to FileSyncStore(listOf(newMaps), { incoming }), Types to Phone()))
        val tallies = restoreBackup(open(bytes), new, all, rewriteExisting = false)

        assertEquals(BackupTypeTally(added = 1), tallies[FileSyncTypes.OFFLINE_MAP])
        assertEquals(setOf(FileSyncTypes.OFFLINE_MAP, Steps), tallies.keys)
        assertArrayEquals(map, File(newMaps.directory, "region.map").readBytes())
        assertTrue(incoming.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `files stay out of a backup that did not choose them`() = runTest {
        val maps = Maps("held")
        File(maps.directory, "region.map").writeBytes(ByteArray(10))
        val files = FileSyncStore(listOf(maps), { folder.newFolder("incoming") })
        val store = CompositeSyncStore(listOf(FileSyncTypes.all.toSet() to files, Types to Phone(listOf(item("a")))))

        val (_, counts) = backupOf(store, Types, files)
        assertEquals(mapOf(Steps to 1), counts)
    }

    @Test
    fun `counts fold into the categories the user knows, with what this phone will skip`() {
        val counts = mapOf(Steps to 5, "HeartRateRecord" to 3, Medication to 2, "MedicationDose" to 4, "FromTheFuture" to 1)
        val tallies = mapOf(Steps to BackupTypeTally(added = 4, alreadyHere = 1), Medication to BackupTypeTally(added = 2))
        val rows = backupCategoryRows(counts, availableTypes = setOf(Steps, Medication, "MedicationDose"), tallies = tallies)

        assertEquals(
            listOf(DeviceSyncCategory.ACTIVITY, DeviceSyncCategory.HEART, DeviceSyncCategory.MEDICATIONS, null),
            rows.map { it.category },
        )
        assertEquals(BackupCategoryRow(DeviceSyncCategory.ACTIVITY, count = 5, added = 4, alreadyHere = 1), rows[0])
        assertEquals(BackupCategoryRow(DeviceSyncCategory.HEART, count = 3, skipped = 3), rows[1])
        assertEquals(BackupCategoryRow(DeviceSyncCategory.MEDICATIONS, count = 6, added = 2), rows[2])
        assertEquals(BackupCategoryRow(null, count = 1, skipped = 1), rows[3])
    }

    private companion object {
        const val Password = "a long enough password"
        const val Steps = "StepsRecord"
        const val Medication = "Medication"
        val Types = setOf(Steps, Medication)
    }
}
