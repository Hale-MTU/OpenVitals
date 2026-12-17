package tech.mmarca.openvitals.features.sleep

import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.openvitals.data.repository.contract.FakeSleepNoteRepository
import tech.mmarca.openvitals.data.repository.contract.SleepRepository
import tech.mmarca.openvitals.domain.model.SleepNote
import tech.mmarca.openvitals.util.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SleepDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val notes = FakeSleepNoteRepository()
    private val savedAt = Instant.parse("2026-12-11T08:00:00Z")

    @Test fun `initial load fetches selected sleep session`() = runTest {
        val session = sleepSession(id = "sleep-1")
        val repo = mockk<SleepRepository>()
        coEvery { repo.loadSleepSession("sleep-1") } returns session

        val vm = SleepDetailViewModel(repo, "sleep-1", notes)

        assertFalse(vm.uiState.value.isLoading)
        assertEquals(session, vm.uiState.value.session)
        assertNull(vm.uiState.value.error)
        coVerify(exactly = 1) { repo.loadSleepSession("sleep-1") }
    }

    @Test fun `missing sleep session sets not found error`() = runTest {
        val repo = mockk<SleepRepository>()
        coEvery { repo.loadSleepSession("missing") } returns null

        val vm = SleepDetailViewModel(repo, "missing", notes)

        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.session)
        assertEquals(ScreenError.NotFound, vm.uiState.value.error)
    }

    @Test fun `blank sleep id fails without calling repository`() = runTest {
        val repo = mockk<SleepRepository>(relaxed = true)

        val vm = SleepDetailViewModel(repo, "", notes)

        assertFalse(vm.uiState.value.isLoading)
        assertEquals(ScreenError.MissingArgument, vm.uiState.value.error)
        coVerify(exactly = 0) { repo.loadSleepSession(any()) }
    }

    @Test fun `load failure sets error and clears loading`() = runTest {
        val repo = mockk<SleepRepository>()
        coEvery { repo.loadSleepSession("sleep-1") } throws RuntimeException("timeout")

        val vm = SleepDetailViewModel(repo, "sleep-1", notes)

        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.session)
        assertEquals(ScreenError.Message("timeout"), vm.uiState.value.error)
    }

    @Test fun `a deleted entry closes the screen, a failed delete says why and leaves it`() = runTest {
        val session = sleepSession(id = "typed")
        val repo = mockk<SleepRepository>()
        coEvery { repo.loadSleepSession("typed") } returns session
        coEvery { repo.loadEditableSleepEntries(session) } returns listOf(session)
        coEvery { repo.deleteSleepEntry("typed") } throws RuntimeException("timeout") andThen Unit
        val vm = SleepDetailViewModel(repo, "typed", notes)
        var closed = 0

        vm.deleteEntry("another", onDeleted = { closed++ })
        vm.deleteEntry("typed", onDeleted = { closed++ })
        assertEquals(0, closed)
        assertEquals(ScreenError.Message("timeout"), vm.uiState.value.deleteError)

        vm.deleteEntry("typed", onDeleted = { closed++ })
        assertEquals(1, closed)
        coVerify(exactly = 0) { repo.deleteSleepEntry("another") }
    }

    @Test fun `a session written again by its app shows as it is now`() = runTest {
        val rewritten = sleepSession(id = "sleep-1").let { it.copy(endTime = it.endTime.plusSeconds(1_800)) }
        val repo = mockk<SleepRepository>()
        coEvery { repo.loadSleepSession("sleep-1") } returnsMany listOf(sleepSession(id = "sleep-1"), rewritten)
        coEvery { repo.loadEditableSleepEntries(any()) } returns emptyList()
        val copyChanged = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val mirrorSync = mockk<tech.mmarca.openvitals.data.mirror.sync.MirrorSync> {
            io.mockk.every { dataChanged } returns copyChanged
        }
        val vm = SleepDetailViewModel(repo, "sleep-1", notes, mirrorSync = mirrorSync)

        copyChanged.emit(Unit)

        assertEquals(rewritten, vm.uiState.value.session)
    }

    @Test fun `coming back from the form shows the edited session`() = runTest {
        val edited = sleepSession(id = "typed").let { it.copy(endTime = it.endTime.plusSeconds(600)) }
        val repo = mockk<SleepRepository>()
        coEvery { repo.loadSleepSession("typed") } returnsMany listOf(sleepSession(id = "typed"), edited)
        coEvery { repo.loadEditableSleepEntries(any()) } returns emptyList()
        val vm = SleepDetailViewModel(repo, "typed", notes)

        vm.onResume()

        assertEquals(edited, vm.uiState.value.session)
    }

    @Test fun `the session opens with its note`() = runTest {
        val session = sleepSession(id = "sleep-1")
        notes.stored[session.startTime] = SleepNote(session.startTime, "late coffee", savedAt)
        val repo = mockk<SleepRepository>()
        coEvery { repo.loadSleepSession("sleep-1") } returns session

        val vm = SleepDetailViewModel(repo, "sleep-1", notes)

        assertEquals("late coffee", vm.uiState.value.note)
    }

    @Test fun `a saved note shows at once, and an empty one removes it`() = runTest {
        val session = sleepSession(id = "sleep-1")
        val repo = mockk<SleepRepository>()
        coEvery { repo.loadSleepSession("sleep-1") } returns session
        val vm = SleepDetailViewModel(repo, "sleep-1", notes) { savedAt }

        vm.saveNote("  warm room ")

        assertEquals("warm room", vm.uiState.value.note)
        assertEquals(SleepNote(session.startTime, "warm room", savedAt), notes.stored[session.startTime])

        vm.saveNote("")

        assertNull(vm.uiState.value.note)
    }

    @Test fun `a note that cannot be saved says so and leaves the screen as it was`() = runTest {
        val session = sleepSession(id = "sleep-1")
        val repo = mockk<SleepRepository>()
        coEvery { repo.loadSleepSession("sleep-1") } returns session
        val vm = SleepDetailViewModel(repo, "sleep-1", notes)
        notes.failSaves = true

        vm.saveNote("warm room")

        assertTrue(vm.uiState.value.noteSaveFailed)
        assertNull(vm.uiState.value.note)
        assertEquals(session, vm.uiState.value.session)
    }

    private fun sleepSession(id: String) = SleepData(
        id = id,
        title = "Night sleep",
        startTime = Instant.EPOCH,
        endTime = Instant.EPOCH.plusSeconds(28_800),
        durationMs = 28_800_000,
        source = "test",
    )
}
