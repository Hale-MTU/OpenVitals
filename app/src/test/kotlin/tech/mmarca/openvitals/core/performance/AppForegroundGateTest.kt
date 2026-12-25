package tech.mmarca.openvitals.core.performance

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppForegroundGateTest {
    private val observer = slot<DefaultLifecycleObserver>()
    private val owner = mockk<LifecycleOwner> {
        every { lifecycle } returns mockk<Lifecycle> { every { addObserver(capture(observer)) } returns Unit }
    }
    private val gate = AppForegroundGate().apply { registerProcessLifecycle(owner) }

    @Test fun `an app left before the wait is known to be left after it`() = runTest {
        observer.captured.onStart(owner)
        // Left now: the process lifecycle says so 700 ms later.
        launch {
            delay(700)
            observer.captured.onStop(owner)
        }
        assertTrue(gate.isForeground)

        gate.awaitStopReport()

        assertFalse(gate.isForeground)
    }
}
