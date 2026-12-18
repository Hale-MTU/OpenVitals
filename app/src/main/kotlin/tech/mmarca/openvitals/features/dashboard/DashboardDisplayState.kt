package tech.mmarca.openvitals.features.dashboard

import androidx.compose.runtime.Immutable
import java.time.Instant
import tech.mmarca.healthcalculations.insights.SleepScoreConfidence
import tech.mmarca.healthcalculations.model.CaloriesBurnedSource
import tech.mmarca.healthcalculations.model.DashboardWeeklyCardioLoad
import tech.mmarca.openvitals.core.presentation.DisplayValue
import tech.mmarca.openvitals.features.cycle.CycleSecondaryLine

@Immutable
data class DashboardDisplayState(
    val widgets: Map<DashboardWidgetId, DashboardWidgetDisplayModel> = emptyMap(),
    /** Ids materialised only by `includeUnsupported`. Kept out of the carousel; the add tray shows them. */
    val unsupportedIds: Set<DashboardWidgetId> = emptySet(),
    /** Each tile's last answer to [isDemotableEmptyTile]. A tile keeps it while it reloads. */
    val lastDemoted: Map<DashboardWidgetId, Boolean> = emptyMap(),
)

@Immutable
data class DashboardWidgetDisplayModel(
    val id: DashboardWidgetId,
    val value: DisplayValue? = null,
    val hasValue: Boolean = true,
    val progress: DashboardWidgetProgressModel? = null,
    val isLoading: Boolean = false,
    val caloriesSubtitle: CaloriesBurnedSource? = null,
    val sleepScore: SleepScoreDisplay? = null,
    val weeklyCardioLoad: DashboardWeeklyCardioLoad? = null,
    val cycle: CycleWidgetDisplay? = null,
    /** The OpenWatch tile's watch, for [DashboardWidgetId.OPENWATCH]. */
    val openWatch: tech.mmarca.openvitals.openwatch.OpenWatchTileDisplay? = null,
    /** Today's doses and the next one, for [DashboardWidgetId.MEDICATIONS]. */
    val medications: tech.mmarca.openvitals.features.medications.MedicationsTileDisplay? = null,
    val measurementSubtitle: String? = null,
    /** Consumed-today figure shown under the active-caffeine headline. */
    val caffeineConsumedTodayMg: Long? = null,
    val bodyEnergySubtitle: BodyEnergyTileSubtitle? = null,
    val showTitle: Boolean = true,
    val requiresNoDataMessage: Boolean = false,
    val isNotSetUp: Boolean = false,
    /** The metric has records in its recent lookback, just none for the selected day. */
    val hasRecentHistory: Boolean = false,
    /** Health Connect refused the tile's last read, so "no data" is not an answer; the tile holds its place. */
    val degraded: Boolean = false,
    /** What the tile's chart draws at a size that has one; null when there is nothing to chart. */
    val detail: DashboardTileDetailDisplay? = null,
)

@Immutable
data class DashboardWidgetProgressModel(
    val fraction: Float,
    val goalLabelValue: DisplayValue,
)

@Immutable
data class SleepScoreDisplay(
    val score: Int,
    val confidence: SleepScoreConfidence,
    val rating: SleepScoreRating,
)

enum class SleepScoreRating {
    EXCELLENT,
    GOOD,
    FAIR,
    POOR,
}

@Immutable
sealed interface CycleWidgetDisplay {
    /** The recorded cycle day, with the phase or the estimate under it. */
    data class RecordedDay(val day: Int, val secondary: CycleSecondaryLine) : CycleWidgetDisplay
    data class MenstruationDays(val days: Int) : CycleWidgetDisplay
    data class OvulationTests(val count: Int) : CycleWidgetDisplay
    data class BasalTemperature(val celsius: Double) : CycleWidgetDisplay
}

internal fun sleepScoreRatingFor(score: Int): SleepScoreRating =
    when {
        score >= 90 -> SleepScoreRating.EXCELLENT
        score >= 80 -> SleepScoreRating.GOOD
        score >= 60 -> SleepScoreRating.FAIR
        else -> SleepScoreRating.POOR
    }

internal fun goalProgressModel(
    current: Double,
    target: Double,
    goalLabelValue: DisplayValue,
): DashboardWidgetProgressModel? {
    if (target <= 0.0) return null
    return DashboardWidgetProgressModel(
        fraction = (current / target).toFloat().coerceIn(0f, 1f),
        goalLabelValue = goalLabelValue,
    )
}

/**
 * Whether this tile renders its no-data message. Outside edit mode such
 * tiles sink below tiles with data. A loading tile holds its place.
 */
data class BodyEnergyTileSubtitle(
    val startScore: Int,
    val charged: Int,
    val drained: Int,
)

/**
 * Whether this tile may be sorted to the back. Only a tile empty today and
 * with nothing in its recent lookback: a sleep tile empty every morning must
 * hold its spot. A "not set up" tile is the entry point and is never demoted.
 * Nor is a tile Health Connect refused: with every read refused, every tile
 * sank, and the grid the user had arranged in edit mode looked nothing like it.
 */
internal fun DashboardWidgetDisplayModel.isDemotableEmptyTile(): Boolean =
    showsNoDataMessage() && !isNotSetUp && !hasRecentHistory && !degraded

/**
 * Whether the tile sorts to the back. A loading tile is not empty, so it
 * keeps its last answer. Null when it has not answered yet.
 */
internal fun DashboardDisplayState.isDemoted(id: DashboardWidgetId): Boolean? {
    val model = widgets[id] ?: return null
    return if (model.isLoading) lastDemoted[id] else model.isDemotableEmptyTile()
}

/**
 * Whether the edit grid draws [id]: the tiles the mapper made, and of those an
 * unsupported metric only once the user placed it. The screen draws this set
 * and the view model works a move out over it. A saved id with no tile (no
 * watch, no medication tracked) counted only there put every page break one
 * cell off the screen's, so a drop between two pages reshuffled the first.
 */
internal fun DashboardDisplayState.isInEditGrid(
    id: DashboardWidgetId,
    placedIds: Set<DashboardWidgetId>,
): Boolean = id in widgets && !(id in unsupportedIds && id !in placedIds)

/** Fills [DashboardDisplayState.lastDemoted], carrying [previous] answers over for loading tiles. */
internal fun DashboardDisplayState.withLastDemoted(
    previous: Map<DashboardWidgetId, Boolean>,
): DashboardDisplayState {
    val carried = copy(lastDemoted = previous)
    return copy(
        lastDemoted = widgets.keys.mapNotNull { id -> carried.isDemoted(id)?.let { id to it } }.toMap(),
    )
}

internal fun DashboardWidgetDisplayModel.showsNoDataMessage(): Boolean = when {
    isLoading -> false
    isNotSetUp -> true
    id == DashboardWidgetId.CYCLE -> cycle == null
    // Static: it has no data to lack, so it never sinks.
    id == DashboardWidgetId.MEDICAL_RECORDS -> false
    id == DashboardWidgetId.OPENWATCH -> openWatch == null
    id == DashboardWidgetId.MEDICATIONS -> medications == null
    id == DashboardWidgetId.WEEKLY_CARDIO_LOAD || id == DashboardWidgetId.CARDIO_LOAD ->
        weeklyCardioLoad == null
    else -> value == null || !hasValue
}
