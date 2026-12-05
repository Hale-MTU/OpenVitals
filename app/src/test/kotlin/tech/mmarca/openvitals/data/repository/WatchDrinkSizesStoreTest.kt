package tech.mmarca.openvitals.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.util.FakeSharedPreferences

class WatchDrinkSizesStoreTest {

    private val prefs = FakeSharedPreferences()

    @Test
    fun `three sizes are kept in their order across a restart, and cleared with null`() {
        val store = WatchDrinkSizesStore(prefs)
        assertNull(store.watchDrinkSizesMillilitersFlow.value)

        assertTrue(store.setWatchDrinkSizesMilliliters(listOf(500, 300, 300)))
        assertEquals(listOf(500, 300, 300), WatchDrinkSizesStore(prefs).watchDrinkSizesMillilitersFlow.value)

        assertTrue(store.setWatchDrinkSizesMilliliters(null))
        assertNull(WatchDrinkSizesStore(prefs).watchDrinkSizesMillilitersFlow.value)
    }

    @Test
    fun `fewer than three sizes or one out of range is refused, and what was chosen stays`() {
        val store = WatchDrinkSizesStore(prefs)
        store.setWatchDrinkSizesMilliliters(listOf(250, 500, 750))

        assertFalse(store.setWatchDrinkSizesMilliliters(listOf(250, 500)))
        assertFalse(store.setWatchDrinkSizesMilliliters(listOf(250, 500, 0)))
        assertFalse(store.setWatchDrinkSizesMilliliters(listOf(250, 500, 5_001)))

        assertEquals(listOf(250, 500, 750), store.watchDrinkSizesMillilitersFlow.value)
    }

    @Test
    fun `a stored entry that is not three sizes reads as none chosen`() {
        prefs.edit().putString("watch_drink_sizes_ml", "250,abc,750").apply()

        assertNull(WatchDrinkSizesStore(prefs).watchDrinkSizesMillilitersFlow.value)
    }
}
