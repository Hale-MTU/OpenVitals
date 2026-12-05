package tech.mmarca.openvitals.openwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.WatchDrinkSizesPreferences
import tech.mmarca.openvitals.domain.preferences.UnitSystem

class OpenWatchDrinkSizesCardTest {

    @Test
    fun `three typed sizes are whole milliliters, with a decimal comma too`() {
        assertEquals(listOf(300, 500, 300), watchDrinkSizesOf(listOf("300", " 500 ", "300"), UnitSystem.METRIC))
        assertEquals(listOf(355, 500, 710), watchDrinkSizesOf(listOf("12", "16,9", "24.0"), UnitSystem.IMPERIAL))
    }

    @Test
    fun `an empty field, a size out of range or no number gives nothing to save`() {
        assertNull(watchDrinkSizesOf(listOf("300", "", "300"), UnitSystem.METRIC))
        assertNull(watchDrinkSizesOf(listOf("300", "0", "300"), UnitSystem.METRIC))
        assertNull(watchDrinkSizesOf(listOf("300", "5001", "300"), UnitSystem.METRIC))
        assertNull(watchDrinkSizesOf(listOf("300", "1.2.3", "300"), UnitSystem.METRIC))
        assertNull(watchDrinkSizesOf(listOf("12", "170", "12"), UnitSystem.IMPERIAL))
    }

    @Test
    fun `the bounds the range message names are sizes that are taken`() {
        for (unitSystem in UnitSystem.entries) {
            for (bound in listOf(WatchDrinkSizesPreferences.MIN_MILLILITERS, WatchDrinkSizesPreferences.MAX_MILLILITERS)) {
                val text = watchDrinkSizeBound(bound, unitSystem)
                assertEquals("$unitSystem $text", 3, watchDrinkSizesOf(List(3) { text }, unitSystem)?.size)
            }
        }
    }
}
