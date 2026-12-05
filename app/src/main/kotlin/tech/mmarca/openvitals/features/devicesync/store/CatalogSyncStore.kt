package tech.mmarca.openvitals.features.devicesync.store

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import tech.mmarca.openvitals.data.local.beverage.BeverageEntity
import tech.mmarca.openvitals.data.local.beverage.BeverageStore
import tech.mmarca.openvitals.data.local.food.FoodDao
import tech.mmarca.openvitals.data.local.food.FoodEntity
import tech.mmarca.openvitals.data.local.food.FoodNutrientEntity
import tech.mmarca.openvitals.data.local.food.FoodWithNutrients
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore

/** Wire type names of the drink and food catalogs. A phone that does not list them is never sent them. */
object CatalogSyncTypes {
    const val BEVERAGE = "Beverage"
    const val FOOD = "Food"
    val all: List<String> = listOf(BEVERAGE, FOOD)
}

/**
 * The drinks and foods the user made, which Health Connect has no type for.
 *
 * A row travels whole, keyed by its id and the time it was last changed, so an unchanged row is
 * already present on the other phone. When both phones changed it, the later change wins; a
 * deletion is a change like any other. A row from before edit times were kept (0) is added where
 * it is missing and never replaces one. Its place in the list stays this phone's.
 */
class CatalogSyncStore(
    private val beverages: BeverageStore,
    private val foods: FoodDao,
) : SyncRecordStore {

    /** Edit times by key, read once with the keys; or on the first write when the keys pass was skipped. */
    @Volatile
    private var local: Map<String, Long>? = null

    override fun readKeys(types: Set<String>): Flow<String> = flow {
        val versions = loadLocal()
        for ((type, prefix) in listOf(CatalogSyncTypes.BEVERAGE to BeveragePrefix, CatalogSyncTypes.FOOD to FoodPrefix)) {
            if (type !in types) continue
            versions.filterKeys { it.startsWith(prefix) }.forEach { (held, at) -> emit(key(prefix, held.removePrefix(prefix), at)) }
        }
    }

    override fun readItemChunks(types: Set<String>, chunkSize: Int): Flow<List<SyncItem>> = flow {
        val items = buildList {
            if (CatalogSyncTypes.BEVERAGE in types) beverages.allForSync().forEach { add(beverageItem(it)) }
            if (CatalogSyncTypes.FOOD in types) foods.allFoods().forEach { add(foodItem(it)) }
        }
        items.chunked(chunkSize.coerceAtLeast(1)).forEach { emit(it) }
    }

    override fun accepts(item: SyncItem): Boolean {
        val local = local ?: return true
        return wanted(local, item)
    }

    override suspend fun writeItems(items: List<SyncItem>): Set<String> {
        val local = loadLocal()
        val landed = mutableSetOf<String>()
        for (item in items) {
            if (!wanted(local, item)) continue
            val json = runCatching { Json.parseToJsonElement(item.payload.toString(Charsets.UTF_8)).jsonObject }
                .getOrNull() ?: continue
            val written = runCatching {
                when (item.recordType) {
                    CatalogSyncTypes.BEVERAGE -> beverages.putFromSync(json.toBeverage())
                    CatalogSyncTypes.FOOD -> putFood(json)
                    else -> return@runCatching false
                }
                true
            }.getOrDefault(false)
            if (written) landed += item.key
        }
        // What landed is this phone's now: a later copy of the same version is already present.
        this.local = null
        return landed
    }

    private fun wanted(local: Map<String, Long>, item: SyncItem): Boolean {
        val prefix = prefixOf(item.recordType) ?: return false
        val (id, at) = parseKey(item.key, prefix) ?: return false
        val held = local[prefix + id] ?: return true
        return at > held
    }

    private suspend fun loadLocal(): Map<String, Long> = local ?: buildMap {
        beverages.allForSync().forEach { put(BeveragePrefix + it.id, it.updatedAtMillis) }
        foods.allFoods().forEach { put(FoodPrefix + it.food.id, it.food.updatedAtMillis) }
    }.also { local = it }

    private suspend fun putFood(json: JsonObject) {
        val id = json.string("id") ?: error("food without id")
        val existing = foods.foodById(id)
        val food = FoodEntity(
            id = id,
            name = json.string("name") ?: error("food without name"),
            category = json.string("category"),
            amountGrams = json.double("amount") ?: error("food without amount"),
            isDeleted = json.bool("deleted") ?: false,
            sortOrder = existing?.sortOrder ?: foods.nextSortOrder(),
            updatedAtMillis = json.long("updated") ?: 0L,
        )
        val nutrients = (json["nutrients"] as? JsonObject).orEmpty().mapNotNull { (name, value) ->
            (value as? JsonPrimitive)?.doubleOrNull?.let { FoodNutrientEntity(foodId = id, nutrient = name, value = it) }
        }
        foods.replace(food, nutrients)
    }

    private fun beverageItem(row: BeverageEntity) = SyncItem(
        key = key(BeveragePrefix, row.id, row.updatedAtMillis),
        recordType = CatalogSyncTypes.BEVERAGE,
        payload = buildJsonObject {
            put("id", row.id)
            put("name", row.name)
            put("category", row.category)
            put("volume", row.volumeMilliliters)
            put("multiplier", row.hydrationMultiplier)
            put("preloaded", row.isPreloaded)
            put("deleted", row.isDeleted)
            put("updated", row.updatedAtMillis)
            put("energy", row.energyKcal)
            put("protein", row.proteinGrams)
            put("carbs", row.totalCarbohydrateGrams)
            put("fat", row.totalFatGrams)
            put("fiber", row.dietaryFiberGrams)
            put("sugar", row.sugarGrams)
            put("saturated", row.saturatedFatGrams)
            put("sodium", row.sodiumGrams)
            put("potassium", row.potassiumGrams)
            put("calcium", row.calciumGrams)
            put("caffeine", row.caffeineGrams)
        }.toString().toByteArray(Charsets.UTF_8),
    )

    private fun foodItem(row: FoodWithNutrients) = SyncItem(
        key = key(FoodPrefix, row.food.id, row.food.updatedAtMillis),
        recordType = CatalogSyncTypes.FOOD,
        payload = buildJsonObject {
            put("id", row.food.id)
            put("name", row.food.name)
            put("category", row.food.category)
            put("amount", row.food.amountGrams)
            put("deleted", row.food.isDeleted)
            put("updated", row.food.updatedAtMillis)
            put("nutrients", buildJsonObject { row.nutrients.forEach { put(it.nutrient, it.value) } })
        }.toString().toByteArray(Charsets.UTF_8),
    )

    private companion object {
        const val BeveragePrefix = "beverage:"
        const val FoodPrefix = "food:"

        /** Unique beside every other store's keys, which start `sync_` or `medical|`. */
        fun key(prefix: String, id: String, updatedAtMillis: Long) = "catalog|$prefix$id|$updatedAtMillis"

        fun prefixOf(recordType: String): String? = when (recordType) {
            CatalogSyncTypes.BEVERAGE -> BeveragePrefix
            CatalogSyncTypes.FOOD -> FoodPrefix
            else -> null
        }

        fun parseKey(key: String, prefix: String): Pair<String, Long>? {
            val body = key.removePrefix("catalog|").takeIf { it != key && it.startsWith(prefix) } ?: return null
            val at = body.substringAfterLast('|').toLongOrNull() ?: return null
            return body.removePrefix(prefix).substringBeforeLast('|') to at
        }
    }
}

private fun JsonObject.toBeverage() = BeverageEntity(
    id = string("id") ?: error("drink without id"),
    name = string("name") ?: error("drink without name"),
    category = string("category"),
    volumeMilliliters = double("volume") ?: error("drink without volume"),
    hydrationMultiplier = double("multiplier") ?: 1.0,
    isPreloaded = bool("preloaded") ?: false,
    isDeleted = bool("deleted") ?: false,
    sortOrder = 0,
    energyKcal = double("energy"),
    proteinGrams = double("protein"),
    totalCarbohydrateGrams = double("carbs"),
    totalFatGrams = double("fat"),
    dietaryFiberGrams = double("fiber"),
    sugarGrams = double("sugar"),
    saturatedFatGrams = double("saturated"),
    sodiumGrams = double("sodium"),
    potassiumGrams = double("potassium"),
    calciumGrams = double("calcium"),
    caffeineGrams = double("caffeine"),
    updatedAtMillis = long("updated") ?: 0L,
)

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
