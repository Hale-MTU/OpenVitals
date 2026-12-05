package tech.mmarca.openvitals.features.settings

import androidx.health.connect.client.permission.HealthPermission
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.sync.MirrorStatus
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync
import tech.mmarca.openvitals.healthconnect.HealthConnectManager
import tech.mmarca.openvitals.healthconnect.HealthConnectSyncGate

class HealthMirrorSettingsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val sync = mockk<MirrorSync>(relaxed = true)
    private val manager = mockk<HealthConnectManager>()
    private val gate = mockk<HealthConnectSyncGate>()
    private val background = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    private val history = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { sync.dataChanged } returns MutableSharedFlow()
        coEvery { sync.status() } returns MirrorStatus(lastPullMillis = 1L, historyComplete = false, records = 12, bytes = 4096)
        every { gate.isEnabled } returns true
        every { manager.requestableAllPermissions } returns setOf(background, history)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the grants the copy needs are offered when missing, and not when given`() = runTest(dispatcher) {
        coEvery { manager.grantedPermissions() } returns setOf(history)

        val viewModel = HealthMirrorSettingsViewModel(sync, manager, gate)
        advanceUntilIdle()

        assertThat(viewModel.state.value.missingBackgroundRead).isTrue()
        assertThat(viewModel.state.value.missingHistoryRead).isFalse()
        assertThat(viewModel.state.value.status?.records).isEqualTo(12)
    }

    @Test
    fun `a grant this Health Connect does not offer is not asked for`() = runTest(dispatcher) {
        every { manager.requestableAllPermissions } returns emptySet()
        coEvery { manager.grantedPermissions() } returns emptySet()

        val viewModel = HealthMirrorSettingsViewModel(sync, manager, gate)
        advanceUntilIdle()

        assertThat(viewModel.state.value.missingBackgroundRead).isFalse()
        assertThat(viewModel.state.value.missingHistoryRead).isFalse()
    }

    @Test
    fun `rebuild asks the sync to start over, once at a time`() = runTest(dispatcher) {
        coEvery { manager.grantedPermissions() } returns emptySet()
        val viewModel = HealthMirrorSettingsViewModel(sync, manager, gate)
        advanceUntilIdle()

        viewModel.rebuild()
        viewModel.rebuild()
        advanceUntilIdle()

        coVerify(exactly = 1) { sync.rebuild() }
        assertThat(viewModel.state.value.rebuilding).isFalse()
    }
}
