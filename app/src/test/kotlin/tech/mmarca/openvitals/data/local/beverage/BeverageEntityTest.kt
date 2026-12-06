package tech.mmarca.openvitals.data.local.beverage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.domain.model.BeverageCategory
import tech.mmarca.openvitals.domain.model.CustomHydrationDrink
import tech.mmarca.openvitals.domain.model.NutritionNutrient

class BeverageEntityTest {
    @Test
    fun `preloaded defaults include water category drinks`() {
        val waters = BeverageWithNutrients.preloadedDefaults()
            .take(2)
            .map(BeverageWithNutrients::toDomain)

        assertEquals(listOf("openvitals-still-water", "openvitals-gasified-water"), waters.map { it.id })
        assertEquals(listOf("Still water", "Gasified water"), waters.map { it.name })
        waters.forEach { water ->
            assertEquals(100.0, water.volumeMilliliters, 0.001)
            assertEquals(1.0, water.hydrationMultiplier, 0.001)
            assertEquals(BeverageCategory.WATER, water.category)
            assertEquals(true, water.isPreloaded)
            assertTrue(water.nutrientValues.isEmpty())
        }
    }

    @Test
    fun `preloaded defaults seed the caffeine catalog after the waters`() {
        val defaults = BeverageWithNutrients.preloadedDefaults().map { it.beverage }

        // Sort orders are contiguous starting at 0 (waters), then the catalog.
        assertEquals(0, defaults[0].sortOrder)
        assertEquals(1, defaults[1].sortOrder)
        assertEquals(2, defaults[2].sortOrder)
        assertTrue(defaults.size > 2)
        // Catalog presets carry the caffeinehealth- id prefix and are preloaded.
        val firstPreset = defaults[2]
        assertTrue(firstPreset.id.startsWith("caffeinehealth-"))
        assertTrue(firstPreset.isPreloaded)
        assertFalse(firstPreset.isDeleted)
    }

    @Test
    fun `a drink keeps a row for each nutrient above zero, and reads back without unknown ones`() {
        val drink = CustomHydrationDrink(
            id = "juice",
            name = "Juice",
            volumeMilliliters = 250.0,
            nutrientValues = mapOf(
                NutritionNutrient.VITAMIN_C to 0.05,
                NutritionNutrient.VITAMIN_E to 0.002,
                NutritionNutrient.SUGAR to 0.0,
                NutritionNutrient.IRON to Double.NaN,
            ),
        )

        val stored = BeverageWithNutrients.fromDomain(drink, sortOrder = 0)
        val fromNewerVersion = stored.copy(nutrients = stored.nutrients + BeverageNutrientEntity("juice", "VITAMIN_X", 1.0))

        assertEquals(setOf("VITAMIN_C", "VITAMIN_E"), stored.nutrients.map { it.nutrient }.toSet())
        assertEquals(
            mapOf(NutritionNutrient.VITAMIN_C to 0.05, NutritionNutrient.VITAMIN_E to 0.002),
            fromNewerVersion.toDomain().nutrientValues,
        )
    }
}
