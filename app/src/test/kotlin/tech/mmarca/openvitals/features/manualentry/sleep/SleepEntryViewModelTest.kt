package tech.mmarca.openvitals.features.manualentry.sleep

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.data.repository.contract.FakeSleepNoteRepository
import tech.mmarca.openvitals.data.repository.contract.SleepRepository
import tech.mmarca.openvitals.domain.model.SleepNote
import tech.mmarca.openvitals.domain.model.SleepWriteRequest
import tech.mmarca.openvitals.util.MainDispatcherRule

class SleepEntryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val now = Instant.parse("2026-12-16T09:30:00Z")
    private val notes = FakeSleepNoteRepository()
    private val stored = SleepData(
        id = "typed",
        startTime = Instant.parse("2026-12-14T22:30:00Z"),
        endTime = Instant.parse("2026-12-15T06:45:00Z"),
        durationMs = 0,
        source = "tech.mmarca.openvitals",
    )

    @Test fun `a typed night is written once and closes the form`() = runTest {
        val repo = repo()
        val vm = viewModel(repo)

        vm.updateFellAsleep(LocalTime.of(0, 20))
        vm.updateWokeUp(LocalTime.of(8, 5))
        vm.save()

        assertTrue(vm.uiState.value.saveCompleted)
        coVerify(exactly = 1) {
            repo.writeSleepEntry(
                SleepWriteRequest(Instant.parse("2026-12-16T00:20:00Z"), Instant.parse("2026-12-16T08:05:00Z")),
            )
        }
    }

    @Test fun `sleep that is not over yet, or has no length, is not written`() = runTest {
        val repo = repo()
        val vm = viewModel(repo)

        vm.updateWokeUp(LocalTime.of(9, 31))
        vm.save()
        assertEquals(SleepEntryError.NOT_OVER_YET, vm.uiState.value.entryError)

        vm.updateWokeUp(LocalTime.of(23, 0))
        assertEquals(null, vm.uiState.value.entryError)
        vm.save()
        assertEquals(SleepEntryError.SAME_TIMES, vm.uiState.value.entryError)

        assertFalse(vm.uiState.value.saveCompleted)
        coVerify(exactly = 0) { repo.writeSleepEntry(any()) }
    }

    @Test fun `without write access nothing can be saved`() = runTest {
        val repo = repo(canWrite = false)
        val vm = viewModel(repo)

        assertFalse(vm.uiState.value.canSave)
        vm.save()

        assertEquals(SleepEntryError.MISSING_WRITE_PERMISSION, vm.uiState.value.entryError)
        coVerify(exactly = 0) { repo.writeSleepEntry(any()) }
    }

    @Test fun `a failed write keeps the form and says why`() = runTest {
        val repo = repo()
        coEvery { repo.writeSleepEntry(any()) } throws RuntimeException("timeout")
        val vm = viewModel(repo)

        vm.save()

        assertEquals(SleepEntryError.WRITE_FAILED, vm.uiState.value.entryError)
        assertEquals(ScreenError.Message("timeout"), vm.uiState.value.writeError)
        assertTrue(vm.uiState.value.canSave)
    }

    @Test fun `an edit opens on the stored times, updates the record and takes its note along`() = runTest {
        val repo = repo()
        coEvery { repo.loadEditableSleepEntry("typed") } returns stored
        notes.stored[stored.startTime] = SleepNote(stored.startTime, "late coffee", stored.endTime)
        val vm = viewModel(repo, editRecordId = "typed")

        assertEquals(LocalDate.of(2026, 12, 15), vm.uiState.value.times.wakeDate)
        assertEquals(LocalTime.of(22, 30), vm.uiState.value.times.fellAsleep)
        vm.updateFellAsleep(LocalTime.of(23, 10))
        vm.save()

        val newStart = Instant.parse("2026-12-14T23:10:00Z")
        coVerify(exactly = 1) { repo.updateSleepEntry("typed", SleepWriteRequest(newStart, stored.endTime)) }
        coVerify(exactly = 0) { repo.writeSleepEntry(any()) }
        assertEquals("late coffee", notes.stored[newStart]?.text)
        assertTrue(notes.stored.getValue(stored.startTime).isRemoved)
    }

    @Test fun `a record that cannot be edited is never overwritten with the defaults`() = runTest {
        val repo = repo()
        coEvery { repo.loadEditableSleepEntry("watch") } returns null
        val vm = viewModel(repo, editRecordId = "watch")

        assertEquals(ScreenError.Text(R.string.screen_error_entry_not_editable), vm.uiState.value.writeError)
        vm.save()

        coVerify(exactly = 0) { repo.updateSleepEntry(any(), any()) }
        coVerify(exactly = 0) { repo.writeSleepEntry(any()) }
    }

    private fun repo(canWrite: Boolean = true): SleepRepository = mockk<SleepRepository>().also { repo ->
        every { repo.sleepWritePermissions } returns setOf("write_sleep")
        coEvery { repo.hasSleepWritePermission() } returns canWrite
        coEvery { repo.writeSleepEntry(any()) } returns "client-id"
        coEvery { repo.updateSleepEntry(any(), any()) } returns Unit
    }

    private fun viewModel(repo: SleepRepository, editRecordId: String? = null) =
        SleepEntryViewModel(repo, notes, editRecordId, now = { now }, zone = { ZoneOffset.UTC })
}
