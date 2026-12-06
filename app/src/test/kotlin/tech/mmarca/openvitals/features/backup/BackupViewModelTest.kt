package tech.mmarca.openvitals.features.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.features.devicesync.DeviceSyncCategory
import tech.mmarca.openvitals.features.devicesync.DeviceSyncStoreSet
import tech.mmarca.openvitals.features.devicesync.DeviceSyncStores
import tech.mmarca.openvitals.features.devicesync.DeviceSyncTypeAccess
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingState
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingStatus
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.openvitals.util.MainDispatcherRule

/** The backup screen's flow: a file out, the same file back in, and what a bad password or a bad file leaves behind. */
class BackupViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** A phone's records. */
    private class Phone(initial: List<SyncItem> = emptyList()) : SyncRecordStore {
        val byKey = linkedMapOf<String, SyncItem>().apply { initial.forEach { put(it.key, it) } }
        var failReads = false

        override fun readKeys(types: Set<String>): Flow<String> = flow {
            byKey.values.filter { it.recordType in types }.forEach { emit(it.key) }
        }

        override fun readItemChunks(types: Set<String>, chunkSize: Int): Flow<List<SyncItem>> = flow {
            if (failReads) throw IOException("read failed")
            byKey.values.filter { it.recordType in types }.chunked(chunkSize).forEach { emit(it) }
        }

        override suspend fun writeItems(items: List<SyncItem>): Set<String> {
            items.forEach { byKey[it.key] = it }
            return items.map { it.key }.toSet()
        }
    }

    /** The picker's files, in memory. */
    private class Files : BackupDocuments(mockk(relaxed = true)) {
        val saved = mutableMapOf<Uri, ByteArrayOutputStream>()
        val discarded = mutableListOf<Uri>()

        override fun write(uri: Uri): OutputStream = ByteArrayOutputStream().also { saved[uri] = it }
        override fun read(uri: Uri): InputStream = ByteArrayInputStream(saved[uri]?.toByteArray() ?: throw IOException("gone"))
        override fun discard(uri: Uri) {
            discarded += uri
            saved.remove(uri)
        }
    }

    /** One settings file, and what was asked of it after a restore. */
    private inner class Settings(private val preferences: FakeSharedPreferences) :
        BackupSettings(mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)) {
        override fun store() = SettingsBackupStore(listOf(SettingsBackupFile("prefs", preferences) { it != "phone_state" }))
        override fun onRestored() { remindersPlanned += 1 }
        override fun restartApp() = Unit
    }

    private var remindersPlanned = 0
    private val files = Files()
    private val uri = mockk<Uri>()

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
    }

    @After
    fun tearDown() = unmockkStatic(Log::class)

    private val recording = MutableStateFlow(ActivityRecordingState())

    private fun viewModel(
        phone: Phone,
        available: Set<String> = setOf(Steps, Heart),
        readable: Set<String> = available,
        preferences: FakeSharedPreferences = FakeSharedPreferences(),
    ): BackupViewModel {
        val stores = mockk<DeviceSyncStores>()
        coEvery { stores.typeAccess() } returns DeviceSyncTypeAccess(readable = readable, readWrite = available)
        coEvery { stores.heldFileBytes() } returns 0L
        every { stores.healthPermissionsToRequest() } returns emptySet()
        every { stores.create(any(), any(), any()) } answers {
            DeviceSyncStoreSet(all = phone, medical = mockk(relaxed = true) { every { heldBack } returns null }, files = mockk(relaxed = true))
        }
        return BackupViewModel(
            context = mockk<Context>(relaxed = true),
            stores = stores,
            settings = Settings(preferences),
            documents = files,
            recordingController = mockk { every { state } returns recording },
            dispatchers = mainDispatcherRule.dispatcherProvider,
        )
    }

    private fun item(key: String, type: String = Steps) = SyncItem(key = key, recordType = type, payload = "p-$key".toByteArray())

    private fun exported(): Phone {
        val old = Phone(listOf(item("a"), item("b"), item("h", Heart)))
        val vm = viewModel(old)
        vm.beginExport()
        vm.export(uri, Password)
        assertEquals(BackupStep.EXPORT_DONE, vm.uiState.value.step)
        assertEquals(listOf(DeviceSyncCategory.ACTIVITY to 2, DeviceSyncCategory.HEART to 1), vm.uiState.value.rows.map { it.category to it.count })
        return old
    }

    @Test
    fun `the suggested file name carries the date and the extension`() = runTest {
        assertEquals("openvitals-2026-12-05.ovbk", viewModel(Phone()).suggestedFileName(java.time.LocalDate.of(2026, 12, 5)))
    }

    @Test
    fun `an exported backup opens to a preview and restores into another phone`() = runTest {
        exported()
        val new = Phone(listOf(item("b")))
        val vm = viewModel(new, available = setOf(Steps))

        vm.chooseRestoreFile(uri)
        assertEquals(BackupStep.RESTORE_PASSWORD, vm.uiState.value.step)
        vm.openBackup(Password)

        val preview = vm.uiState.value.preview!!
        assertEquals(BackupStep.RESTORE_PREVIEW, vm.uiState.value.step)
        assertEquals(
            listOf(BackupCategoryRow(DeviceSyncCategory.ACTIVITY, count = 2), BackupCategoryRow(DeviceSyncCategory.HEART, count = 1, skipped = 1)),
            preview.rows,
        )
        // Opening wrote nothing.
        assertEquals(setOf("b"), new.byKey.keys)

        vm.restore()
        val state = vm.uiState.value
        assertEquals(BackupStep.RESTORE_DONE, state.step)
        assertEquals(setOf("a", "b"), new.byKey.keys)
        assertEquals(1, state.rows.sumOf { it.added })
        assertEquals(1, state.rows.sumOf { it.alreadyHere })
        assertEquals(1, state.rows.sumOf { it.notRestored })
        assertFalse(state.medicalHeldBack)
    }

    @Test
    fun `a wrong password stays on the password step and writes nothing`() = runTest {
        exported()
        val new = Phone()
        val vm = viewModel(new)

        vm.chooseRestoreFile(uri)
        vm.openBackup("not the password")

        assertEquals(BackupStep.RESTORE_PASSWORD, vm.uiState.value.step)
        assertEquals(BackupError.WRONG_PASSWORD, vm.uiState.value.error)
        assertNull(vm.uiState.value.preview)
        vm.restore()
        assertTrue(new.byKey.isEmpty())
    }

    @Test
    fun `a damaged file never reaches the preview`() = runTest {
        exported()
        val whole = files.saved.getValue(uri).toByteArray()
        files.saved[uri] = ByteArrayOutputStream().apply { write(whole, 0, whole.size - 40) }
        val new = Phone()
        val vm = viewModel(new)

        vm.chooseRestoreFile(uri)
        vm.openBackup(Password)

        assertEquals(BackupError.DAMAGED, vm.uiState.value.error)
        assertEquals(BackupStep.RESTORE_PASSWORD, vm.uiState.value.step)
        assertTrue(new.byKey.isEmpty())
    }

    @Test
    fun `a file that is not a backup says so`() = runTest {
        files.saved[uri] = ByteArrayOutputStream().apply { write("{\"format\":1}".toByteArray()) }
        val vm = viewModel(Phone())
        vm.chooseRestoreFile(uri)
        vm.openBackup(Password)
        assertEquals(BackupError.NOT_A_BACKUP, vm.uiState.value.error)
    }

    @Test
    fun `an export that fails takes its half-written file with it`() = runTest {
        val phone = Phone(listOf(item("a"))).apply { failReads = true }
        val vm = viewModel(phone)
        vm.beginExport()
        vm.export(uri, Password)

        assertEquals(BackupStep.EXPORT_PASSWORD, vm.uiState.value.step)
        assertEquals(BackupError.WRITE_FAILED, vm.uiState.value.error)
        assertEquals(listOf(uri), files.discarded)
    }

    @Test
    fun `a type this phone may read and not write still goes into the backup`() = runTest {
        val old = Phone(listOf(item("a"), item("h", Heart)))
        val vm = viewModel(old, available = setOf(Steps), readable = setOf(Steps, Heart))
        vm.beginExport()
        vm.export(uri, Password)

        assertEquals(
            listOf(BackupCategoryRow(DeviceSyncCategory.ACTIVITY, count = 1), BackupCategoryRow(DeviceSyncCategory.HEART, count = 1)),
            vm.uiState.value.rows,
        )
        // A phone that may write it takes it.
        val new = Phone()
        val restoring = viewModel(new)
        restoring.chooseRestoreFile(uri)
        restoring.openBackup(Password)
        restoring.restore()
        assertEquals(setOf("a", "h"), new.byKey.keys)
    }

    @Test
    fun `nothing starts while an activity recording holds the foreground slot`() = runTest {
        val phone = Phone(listOf(item("a")))
        val vm = viewModel(phone)
        recording.value = ActivityRecordingState(status = ActivityRecordingStatus.RECORDING)
        vm.beginExport()
        vm.export(uri, Password)

        assertEquals(BackupStep.EXPORT_PASSWORD, vm.uiState.value.step)
        assertEquals(BackupError.RECORDING_ACTIVE, vm.uiState.value.error)
        assertTrue(files.saved.isEmpty())
    }

    @Test
    fun `a file the picker made and no export will fill is removed`() = runTest {
        val vm = viewModel(Phone())
        files.write(uri)
        vm.abandonExport(uri)

        assertEquals(listOf(uri), files.discarded)
        assertTrue(files.saved.isEmpty())
    }

    @Test
    fun `leaving the flow forgets the picked file`() = runTest {
        exported()
        val new = Phone()
        val vm = viewModel(new)
        vm.chooseRestoreFile(uri)
        vm.openBackup(Password)
        vm.reset()

        assertEquals(BackupStep.HOME, vm.uiState.value.step)
        assertNull(vm.uiState.value.preview)
        vm.restore()
        assertTrue(new.byKey.isEmpty())
    }

    @Test
    fun `settings alone go into a backup and replace the ones on another phone`() = runTest {
        val old = FakeSharedPreferences().apply {
            edit().putString("unit_system", "IMPERIAL").putInt("goal", 9000).putBoolean("phone_state", true).commit()
        }
        val vm = viewModel(Phone(listOf(item("a"))), preferences = old)
        vm.beginExport()
        vm.setIncludeData(false)
        vm.export(uri, Password)
        assertEquals(listOf(true to 2), vm.uiState.value.rows.map { it.isSettings to it.count })

        val phone = Phone()
        val new = FakeSharedPreferences().apply { edit().putString("unit_system", "METRIC").putInt("goal", 9000).commit() }
        val restoring = viewModel(phone, preferences = new)
        restoring.chooseRestoreFile(uri)
        restoring.openBackup(Password)
        assertTrue(restoring.uiState.value.preview!!.hasSettings)
        assertFalse(restoring.uiState.value.preview!!.hasData)
        restoring.restore()

        val state = restoring.uiState.value
        assertEquals("IMPERIAL", new.getString("unit_system", null))
        assertFalse(new.contains("phone_state"))
        assertTrue(phone.byKey.isEmpty())
        assertEquals(1, state.rows.sumOf { it.added })
        assertEquals(1, state.rows.sumOf { it.alreadyHere })
        assertTrue(state.settingsRestored)
        assertEquals(1, remindersPlanned)
    }

    @Test
    fun `a restore can take the data and leave the settings`() = runTest {
        val old = FakeSharedPreferences().apply { edit().putString("unit_system", "IMPERIAL").commit() }
        val vm = viewModel(Phone(listOf(item("a"))), preferences = old)
        vm.beginExport()
        vm.export(uri, Password)

        val phone = Phone()
        val new = FakeSharedPreferences()
        val restoring = viewModel(phone, preferences = new)
        restoring.chooseRestoreFile(uri)
        restoring.openBackup(Password)
        restoring.setRestoreSettings(false)
        restoring.restore()

        val state = restoring.uiState.value
        assertEquals(setOf("a"), phone.byKey.keys)
        assertFalse(new.contains("unit_system"))
        assertFalse(state.settingsRestored)
        assertEquals(0, state.rows.sumOf { it.notRestored })
        assertEquals(0, remindersPlanned)
    }

    private companion object {
        const val Password = "a long enough password"
        const val Steps = "StepsRecord"
        const val Heart = "HeartRateRecord"
    }
}
