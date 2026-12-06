package tech.mmarca.openvitals.data.local.beverage

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Relation
import tech.mmarca.openvitals.domain.insights.AlcoholHealthDrinkCatalog
import tech.mmarca.openvitals.domain.insights.CaffeineHealthDrinkCatalog
import tech.mmarca.openvitals.domain.insights.CoffeeRecipeDrinkCatalog
import tech.mmarca.openvitals.domain.insights.HydrationDrinkCatalog
import tech.mmarca.openvitals.domain.model.BeverageCategory
import tech.mmarca.openvitals.domain.model.CustomHydrationDrink
import tech.mmarca.openvitals.domain.model.NutritionNutrient

/** A drink in the catalog, the user's or a preloaded one. Its nutrients sit in [BeverageNutrientEntity], one row each. */
@Entity(tableName = "beverages")
data class BeverageEntity(
    @PrimaryKey val id: String,
    val name: String,
    val category: String?,
    @ColumnInfo(name = "volume_milliliters") val volumeMilliliters: Double,
    @ColumnInfo(name = "hydration_multiplier") val hydrationMultiplier: Double,
    @ColumnInfo(name = "is_preloaded") val isPreloaded: Boolean,
    @ColumnInfo(name = "is_deleted") val isDeleted: Boolean = false,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    /** When the user last changed it, for phone-to-phone sync. 0 for a drink never changed. */
    @ColumnInfo(name = "updated_at_millis", defaultValue = "0") val updatedAtMillis: Long = 0,
) {
    /** Null for no category, and for a name this version does not know. */
    val beverageCategory: BeverageCategory?
        get() = category?.let { runCatching { BeverageCategory.valueOf(it) }.getOrNull() }
}

/** One nutrient of a drink, for the drink's volume. Energy in kcal, the rest in grams. */
@Entity(tableName = "beverage_nutrients", primaryKeys = ["beverage_id", "nutrient"])
data class BeverageNutrientEntity(
    @ColumnInfo(name = "beverage_id") val beverageId: String,
    val nutrient: String,
    val value: Double,
)

/**
 * The eleven nutrients `beverages` held as columns up to version 22, by column. The 22 to 23
 * migration and the Flutter import read them into [BeverageNutrientEntity] rows; nothing writes them.
 */
internal val LegacyBeverageNutrientColumns: Map<String, NutritionNutrient> = linkedMapOf(
    "energy_kcal" to NutritionNutrient.ENERGY,
    "protein_grams" to NutritionNutrient.PROTEIN,
    "total_carbohydrate_grams" to NutritionNutrient.TOTAL_CARBOHYDRATE,
    "total_fat_grams" to NutritionNutrient.TOTAL_FAT,
    "dietary_fiber_grams" to NutritionNutrient.DIETARY_FIBER,
    "sugar_grams" to NutritionNutrient.SUGAR,
    "saturated_fat_grams" to NutritionNutrient.SATURATED_FAT,
    "sodium_grams" to NutritionNutrient.SODIUM,
    "potassium_grams" to NutritionNutrient.POTASSIUM,
    "calcium_grams" to NutritionNutrient.CALCIUM,
    "caffeine_grams" to NutritionNutrient.CAFFEINE,
)

data class BeverageWithNutrients(
    @Embedded val beverage: BeverageEntity,
    @Relation(parentColumn = "id", entityColumn = "beverage_id")
    val nutrients: List<BeverageNutrientEntity>,
) {
    /** Unknown nutrient names and non-positive values are dropped, not surfaced. */
    fun toDomain(): CustomHydrationDrink =
        CustomHydrationDrink(
            id = beverage.id,
            name = beverage.name,
            volumeMilliliters = beverage.volumeMilliliters,
            hydrationMultiplier = beverage.hydrationMultiplier,
            nutrientValues = nutrients.mapNotNull { row ->
                val nutrient = runCatching { NutritionNutrient.valueOf(row.nutrient) }.getOrNull()
                    ?: return@mapNotNull null
                row.value.takeIf(::isStorable)?.let { nutrient to it }
            }.toMap(),
            category = beverage.beverageCategory,
            isPreloaded = beverage.isPreloaded,
        )

    companion object {
        /** Every nutrient of [drink] above zero gets a row; SQLite would refuse a NaN. */
        fun fromDomain(
            drink: CustomHydrationDrink,
            sortOrder: Int,
            isPreloaded: Boolean = drink.isPreloaded,
            category: BeverageCategory? = drink.category,
            updatedAtMillis: Long = 0,
        ): BeverageWithNutrients =
            BeverageWithNutrients(
                beverage = BeverageEntity(
                    id = drink.id,
                    name = drink.name,
                    category = category?.name,
                    volumeMilliliters = drink.volumeMilliliters,
                    hydrationMultiplier = drink.hydrationMultiplier,
                    isPreloaded = isPreloaded,
                    sortOrder = sortOrder,
                    updatedAtMillis = updatedAtMillis,
                ),
                nutrients = nutrientRows(drink.id, drink.nutrientValues),
            )

        fun nutrientRows(beverageId: String, values: Map<NutritionNutrient, Double>): List<BeverageNutrientEntity> =
            values.filterValues(::isStorable).map { (nutrient, value) ->
                BeverageNutrientEntity(beverageId = beverageId, nutrient = nutrient.name, value = value)
            }

        fun preloadedDefaults(): List<BeverageWithNutrients> =
            waterDefaults() + PresetCatalogs
                .flatMap(HydrationDrinkCatalog::beveragePresets)
                .mapIndexed { index, drink -> fromDomain(drink, sortOrder = index + 2) }

        private fun isStorable(value: Double): Boolean = value > 0.0 && value.isFinite()

        private fun waterDefaults(): List<BeverageWithNutrients> =
            listOf(
                waterDefault(
                    id = "openvitals-still-water",
                    name = "Still water",
                    sortOrder = 0,
                ),
                waterDefault(
                    id = "openvitals-gasified-water",
                    name = "Gasified water",
                    sortOrder = 1,
                ),
            )

        private fun waterDefault(
            id: String,
            name: String,
            sortOrder: Int,
        ): BeverageWithNutrients =
            fromDomain(
                drink = CustomHydrationDrink(
                    id = id,
                    name = name,
                    volumeMilliliters = 100.0,
                    hydrationMultiplier = 1.0,
                    nutrientValues = emptyMap(),
                    category = BeverageCategory.WATER,
                    isPreloaded = true,
                ),
                sortOrder = sortOrder,
                isPreloaded = true,
                category = BeverageCategory.WATER,
            )

        private val PresetCatalogs: List<HydrationDrinkCatalog> =
            listOf(CaffeineHealthDrinkCatalog, CoffeeRecipeDrinkCatalog, AlcoholHealthDrinkCatalog)
    }
}
