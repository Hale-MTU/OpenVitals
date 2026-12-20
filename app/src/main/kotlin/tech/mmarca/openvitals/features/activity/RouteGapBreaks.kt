package tech.mmarca.openvitals.features.activity

import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

/**
 * Where a saved route's line breaks: before each point more than [routeGapMeters] from the one
 * before it, the rule the recorder draws by ("New route segment after gap"). Health Connect keeps
 * no breaks with a route, so a saved one finds the recorder's again here instead of drawing a
 * straight line across a pause or a lost fix. Null, the setting off, draws one line.
 *
 * The indexes count into this list, in its own order.
 */
internal fun List<ExerciseRoutePoint>.routeGapBreakIndexes(routeGapMeters: Int?): List<Int> {
    val gapMeters = routeGapMeters?.toDouble() ?: return emptyList()
    return (1 until size).filter { index ->
        val previous = this[index - 1]
        val point = this[index]
        haversineMeters(previous.latitude, previous.longitude, point.latitude, point.longitude) > gapMeters
    }
}
