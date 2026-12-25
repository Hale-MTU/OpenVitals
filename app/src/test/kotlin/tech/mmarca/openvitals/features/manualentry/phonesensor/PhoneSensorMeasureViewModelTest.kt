package tech.mmarca.openvitals.features.manualentry.phonesensor

import android.util.Log
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.data.repository.contract.VitalsRepository
import tech.mmarca.openvitals.domain.model.PhoneSensorMeasurement
import tech.mmarca.openvitals.util.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneSensorMeasureViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val sensor = FakeSensor()

    @Before
    fun stubLog() {
        mockkStatic(Log::class)
        every { Log.i(any(), any<String>()) } returns 0
    }

    @After
    fun unstubLog() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `a phone without the sensor cannot start`() = runTest {
        val missing = FakeSensor(isAvailable = false)
        val vm = viewModel(missing)

        vm.start()
        runCurrent()

        assertEquals(PhoneSensorPhase.UNAVAILABLE, vm.uiState.value.phase)
        assertEquals(0, missing.readings.subscriptionCount.value)
    }

    @Test
    fun `a measurement runs to a result and turns the sensor off`() = runTest {
        val vm = viewModel(sensor)

        vm.start()
        runCurrent()
        assertEquals(PhoneSensorPhase.WAITING_FOR_FINGER, vm.uiState.value.phase)
        assertEquals(1, sensor.readings.subscriptionCount.value)

        sensor.readings.emit(
            PhoneOximetryReading(0, 66, fingerOnSensor = true, rawValues = listOf(0f, 66f)),
        )
        runCurrent()
        assertEquals(PhoneSensorPhase.MEASURING, vm.uiState.value.phase)
        assertEquals(66, vm.uiState.value.liveHeartRateBpm)
        assertEquals(1, vm.uiState.value.sensorEventCount)
        assertEquals(listOf(0f, 66f), vm.uiState.value.lastRawValues)
        sensor.readings.emit(PhoneOximetryReading(98, 64, isDone = true, hrvMillis = 38, fingerOnSensor = true))
        runCurrent()

        val state = vm.uiState.value
        assertEquals(PhoneSensorPhase.COMPLETE, state.phase)
        assertEquals(64, state.result?.heartRateBpm)
        assertEquals(98, state.result?.spo2Percent)
        assertEquals(38, state.result?.hrvMillis)
        assertEquals(0, sensor.readings.subscriptionCount.value)
    }

    @Test
    fun `no finger ends in no reading`() = runTest {
        val vm = viewModel(sensor)

        vm.start()
        advanceTimeBy(sensor.timing.waitForFingerMillis + 1_000)

        assertEquals(PhoneSensorPhase.NO_READING, vm.uiState.value.phase)
        assertNull(vm.uiState.value.result)
        assertEquals(0, sensor.readings.subscriptionCount.value)
    }

    @Test
    fun `stop turns the sensor off and returns to idle`() = runTest {
        val vm = viewModel(sensor)
        vm.start()
        runCurrent()

        vm.stop()
        runCurrent()

        assertEquals(PhoneSensorPhase.IDLE, vm.uiState.value.phase)
        assertEquals(0, sensor.readings.subscriptionCount.value)
    }

    @Test
    fun `save writes the result once`() = runTest {
        val repository = repository()
        val vm = viewModel(sensor, repository)
        measure(vm)

        vm.save()
        runCurrent()
        vm.save()
        runCurrent()

        assertTrue(vm.uiState.value.isSaved)
        coVerify(exactly = 1) {
            repository.writePhoneSensorMeasurement(match<PhoneSensorMeasurement> { it.heartRateBpm == 64 && it.spo2Percent == 98 })
        }
    }

    @Test
    fun `a refused save shows a permission error and keeps the result`() = runTest {
        val repository = repository()
        coEvery { repository.writePhoneSensorMeasurement(any()) } throws SecurityException("no")
        val vm = viewModel(sensor, repository)
        measure(vm)

        vm.save()
        runCurrent()

        assertFalse(vm.uiState.value.isSaved)
        assertTrue(vm.uiState.value.writeError is ScreenError.PermissionDenied)
        assertEquals(64, vm.uiState.value.result?.heartRateBpm)
    }

    private suspend fun TestScope.measure(vm: PhoneSensorMeasureViewModel) {
        vm.start()
        runCurrent()
        sensor.readings.emit(PhoneOximetryReading(0, 0, fingerOnSensor = true))
        sensor.readings.emit(PhoneOximetryReading(98, 64, isDone = true, hrvMillis = null))
        runCurrent()
    }

    private fun TestScope.viewModel(
        sensor: PhoneVitalsSensor,
        repository: VitalsRepository = repository(),
    ) = PhoneSensorMeasureViewModel(repository, sensor) { testScheduler.currentTime }

    private fun repository(): VitalsRepository = mockk<VitalsRepository>().also { repo ->
        every { repo.phoneSensorWritePermissions } returns setOf("write")
        coEvery { repo.hasPhoneSensorWritePermission() } returns true
        coEvery { repo.writePhoneSensorMeasurement(any()) } returns Unit
    }

    private class FakeSensor(override val isAvailable: Boolean = true) : PhoneVitalsSensor {
        override val timing = OximetryTiming(expectedMeasureMillis = 30_000)
        val readings = MutableSharedFlow<PhoneOximetryReading>()

        override fun readings(): Flow<PhoneOximetryReading> = readings
    }
}
