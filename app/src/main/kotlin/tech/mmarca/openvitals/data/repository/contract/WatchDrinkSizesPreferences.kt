package tech.mmarca.openvitals.data.repository.contract

import kotlinx.coroutines.flow.StateFlow

/**
 * The three drink sizes a watch offers to add with one press. Chosen here and shared with
 * OpenWatch, which gives them to a Garmin watch's hydration widget as its containers.
 */
interface WatchDrinkSizesPreferences {

    /**
     * The sizes in milliliters, in the order the watch lists them, or null while none are chosen.
     * Only chosen sizes are shared: until then OpenWatch leaves the sizes set on the watch alone.
     */
    val watchDrinkSizesMillilitersFlow: StateFlow<List<Int>?>

    /**
     * Keeps [sizes], or clears the choice when null. Returns false, keeping nothing, for anything
     * but [COUNT] sizes of [MIN_MILLILITERS] to [MAX_MILLILITERS].
     */
    fun setWatchDrinkSizesMilliliters(sizes: List<Int>?): Boolean

    companion object {
        /** A Garmin watch's hydration widget has three containers. */
        const val COUNT = 3

        // The range OpenLink's key takes (water.quick_sizes_ml).
        const val MIN_MILLILITERS = 1
        const val MAX_MILLILITERS = 5_000

        fun accepts(sizes: List<Int>): Boolean =
            sizes.size == COUNT && sizes.all { it in MIN_MILLILITERS..MAX_MILLILITERS }
    }
}
