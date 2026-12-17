package tech.mmarca.openvitals.features.activity.autoexport

import android.net.Uri
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.util.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutAutoExportSettingsViewModelTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private val exporter = mockk<WorkoutAutoExporter>(relaxed = true).also {
        every { it.state } returns MutableStateFlow<WorkoutExportState?>(null)
    }

    @Test fun `a folder result waits for refresh and keeps the original job while action taps are ignored`() = runTest {
        val refreshed = CompletableDeferred<Unit>()
        val applied = CompletableDeferred<Unit>()
        val uri = mockk<Uri>()
        coEvery { exporter.refresh() } coAnswers { refreshed.await() }
        coEvery { exporter.selectFolder(uri, "original-job") } coAnswers { applied.await() }
        val vm = WorkoutAutoExportSettingsViewModel(exporter)

        vm.onFolderPicked(uri, "original-job")
        vm.setEnabled(false)
        vm.setEnabled(false)
        coVerify(exactly = 0) { exporter.selectFolder(any(), any()) }

        refreshed.complete(Unit)
        advanceUntilIdle()
        coVerify(exactly = 1) { exporter.selectFolder(uri, "original-job") }
        assertTrue(vm.action.value.busy)

        applied.complete(Unit)
        advanceUntilIdle()
        coVerify(exactly = 0) { exporter.setEnabled(any()) }
        coVerify(exactly = 0) { exporter.selectFolder(uri, null) }
        assertEquals(WorkoutExportSettingsAction(), vm.action.value)
    }

    @Test fun `a queued regrant failure reports an original folder error without falling back to changing the destination`() = runTest {
        val refreshed = CompletableDeferred<Unit>()
        val uri = mockk<Uri>()
        coEvery { exporter.refresh() } coAnswers { refreshed.await() }
        coEvery { exporter.selectFolder(uri, "finished-job") } throws WorkoutExportFolderUnavailable()
        val vm = WorkoutAutoExportSettingsViewModel(exporter)

        vm.onFolderPicked(uri, "finished-job")
        refreshed.complete(Unit)
        advanceUntilIdle()

        coVerify(exactly = 1) { exporter.selectFolder(uri, "finished-job") }
        coVerify(exactly = 0) { exporter.selectFolder(any(), null) }
        assertEquals(WorkoutExportSettingsAction(errorRes = R.string.workout_auto_export_original_folder), vm.action.value)
    }
}
