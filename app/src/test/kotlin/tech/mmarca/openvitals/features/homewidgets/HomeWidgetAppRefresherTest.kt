package tech.mmarca.openvitals.features.homewidgets

import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The widgets follow the app while it is in use: on coming to the front and on each pull of the local copy. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeWidgetAppRefresherTest {

    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var runs = 0

    private fun TestScope.refresher(refresh: suspend () -> Unit = { runs += 1 }) =
        HomeWidgetAppRefresher(changes, backgroundScope, settleMillis = 1_000, refresh = refresh).also {
            it.start()
            runCurrent()
        }

    /** Past the settle time. The refresher works in the background scope, which `advanceUntilIdle` does not wait for. */
    private fun TestScope.settle() {
        advanceTimeBy(5_000)
        runCurrent()
    }

    @Test
    fun `coming to the front redraws the widgets`() = runTest {
        val refresher = refresher()

        refresher.onStart(mockk())
        settle()

        assertEquals(1, runs)
    }

    @Test
    fun `a pull that brought something redraws the widgets`() = runTest {
        refresher()

        changes.emit(Unit)
        settle()

        assertEquals(1, runs)
    }

    @Test
    fun `asks made before the redraw starts are one redraw`() = runTest {
        val refresher = refresher()

        refresher.request()
        runCurrent()
        refresher.request()
        refresher.request()
        settle()

        assertEquals(1, runs)
    }

    @Test
    fun `an ask made while a redraw runs is one more redraw`() = runTest {
        val reading = CompletableDeferred<Unit>()
        val refresher = refresher {
            runs += 1
            if (runs == 1) reading.await()
        }
        refresher.request()
        settle()
        assertEquals(1, runs)

        // What the first redraw read is about to be stale.
        refresher.request()
        reading.complete(Unit)
        settle()

        assertEquals(2, runs)
    }

    @Test
    fun `a redraw that fails does not stop the next`() = runTest {
        val refresher = refresher {
            runs += 1
            if (runs == 1) error("read failed")
        }

        refresher.request()
        settle()
        refresher.request()
        settle()

        assertEquals(2, runs)
    }

    @Test
    fun `a tile read is whole with a full Health Connect answer or a whole local copy`() = runTest {
        assertTrue(homeWidgetReadsAreWhole(readsOtherAppsData = { true }, copyIsWhole = { false }))
        // A widget placed while the app is closed, without the background-read grant.
        assertTrue(homeWidgetReadsAreWhole(readsOtherAppsData = { false }, copyIsWhole = { true }))
        assertFalse(homeWidgetReadsAreWhole(readsOtherAppsData = { false }, copyIsWhole = { false }))
    }
}
