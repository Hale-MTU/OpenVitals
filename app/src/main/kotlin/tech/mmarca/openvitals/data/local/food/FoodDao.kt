package tech.mmarca.openvitals.data.local.food

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

@Dao
interface FoodDao {
    @Transaction
    @Query("SELECT * FROM foods WHERE is_deleted = 0 ORDER BY sort_order ASC, name COLLATE NOCASE ASC")
    suspend fun activeFoods(): List<FoodWithNutrients>

    @Query("SELECT * FROM foods WHERE id = :id LIMIT 1")
    suspend fun foodById(id: String): FoodEntity?

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM foods")
    suspend fun nextSortOrder(): Int

    @Upsert
    suspend fun upsertFood(food: FoodEntity)

    @Query("DELETE FROM food_nutrients WHERE food_id = :foodId")
    suspend fun deleteNutrients(foodId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNutrients(nutrients: List<FoodNutrientEntity>)

    /** The food and its nutrients land together. The old nutrient rows go, so an edit cannot leave one behind. */
    @Transaction
    suspend fun save(food: FoodEntity, nutrients: List<FoodNutrientEntity>) {
        upsertFood(food)
        deleteNutrients(food.id)
        insertNutrients(nutrients)
    }

    /**
     * Foods from an imported file, all or none. One already here keeps its place, and its category when the
     * file names none. Returns how many were already in the catalog.
     */
    @Transaction
    suspend fun importAll(foods: List<FoodWithNutrients>): Int {
        var sortOrder = nextSortOrder()
        var alreadyPresent = 0
        for ((food, nutrients) in foods) {
            val existing = foodById(food.id)
            if (existing?.isDeleted == false) alreadyPresent++
            save(
                food = food.copy(
                    sortOrder = existing?.sortOrder ?: sortOrder++,
                    category = food.category ?: existing?.category,
                ),
                nutrients = nutrients,
            )
        }
        return alreadyPresent
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceFood(food: FoodEntity)

    /** A whole food from another phone, over whatever this phone held under its id. */
    @Transaction
    suspend fun replace(food: FoodEntity, nutrients: List<FoodNutrientEntity>) {
        replaceFood(food)
        deleteNutrients(food.id)
        insertNutrients(nutrients)
    }

    @Query("UPDATE foods SET is_deleted = 1, updated_at_millis = :nowMillis WHERE id = :id")
    suspend fun softDelete(id: String, nowMillis: Long)

    /** Every food with its nutrients, deleted ones too: a deletion travels to another phone as an edit. */
    @Transaction
    @Query("SELECT * FROM foods")
    suspend fun allFoods(): List<FoodWithNutrients>
}
