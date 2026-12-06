package tech.mmarca.openvitals.data.local.beverage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface BeverageDao {
    @Transaction
    @Query("SELECT * FROM beverages WHERE is_deleted = 0 ORDER BY sort_order ASC, name COLLATE NOCASE ASC")
    suspend fun activeBeverages(): List<BeverageWithNutrients>

    @Query("SELECT * FROM beverages WHERE id = :id LIMIT 1")
    suspend fun beverageById(id: String): BeverageEntity?

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM beverages")
    suspend fun nextSortOrder(): Int

    @Query("SELECT id FROM beverages")
    suspend fun beverageIds(): List<String>

    /**
     * The preloaded drinks not already here, each with its nutrients. A drink already here, deleted
     * or not, keeps what it has: a nutrient the user took out of it stays out.
     */
    @Transaction
    suspend fun insertDefaults(defaults: List<BeverageWithNutrients>) {
        val present = beverageIds().toSet()
        val missing = defaults.filterNot { it.beverage.id in present }
        insertAll(missing.map { it.beverage })
        insertNutrients(missing.flatMap { it.nutrients })
    }

    @Query("DELETE FROM beverage_nutrients WHERE beverage_id = :beverageId")
    suspend fun deleteNutrients(beverageId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNutrients(nutrients: List<BeverageNutrientEntity>)

    /**
     * The drink and its nutrients land together, over whatever was held under its id. The old
     * nutrient rows go, so an edit cannot leave one behind.
     */
    @Transaction
    suspend fun save(beverage: BeverageWithNutrients) {
        insertAll(listOf(beverage.beverage))
        deleteNutrients(beverage.beverage.id)
        insertNutrients(beverage.nutrients)
    }

    @Query("UPDATE beverages SET is_deleted = 1, updated_at_millis = :nowMillis WHERE id = :id")
    suspend fun softDelete(id: String, nowMillis: Long)

    @Query("UPDATE beverages SET category = :category, updated_at_millis = :nowMillis WHERE id = :id")
    suspend fun updateCategory(id: String, category: String?, nowMillis: Long)

    /** Every drink with its nutrients, deleted ones too: a deletion travels to another phone as an edit. */
    @Transaction
    @Query("SELECT * FROM beverages")
    suspend fun allBeverages(): List<BeverageWithNutrients>

    @Query("UPDATE beverages SET sort_order = :sortOrder WHERE id = :id")
    suspend fun updateSortOrder(id: String, sortOrder: Int)

    @Transaction
    suspend fun updateSortOrder(ids: List<String>) {
        ids.forEachIndexed { index, id ->
            updateSortOrder(id, index)
        }
    }

    @Query("DELETE FROM beverages")
    suspend fun deleteAll()

    @Query("DELETE FROM beverage_nutrients")
    suspend fun deleteAllNutrients()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(beverages: List<BeverageEntity>)

    /** Wholesale catalog replacement, for the one-time Flutter migration only. */
    @Transaction
    suspend fun replaceAll(beverages: List<BeverageWithNutrients>) {
        deleteAll()
        deleteAllNutrients()
        insertAll(beverages.map { it.beverage })
        insertNutrients(beverages.flatMap { it.nutrients })
    }
}
