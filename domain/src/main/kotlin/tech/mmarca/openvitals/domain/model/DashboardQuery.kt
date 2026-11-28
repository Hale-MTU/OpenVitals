package tech.mmarca.openvitals.domain.model

import java.time.LocalDate
import tech.mmarca.healthcalculations.preferences.SleepWindow
import tech.mmarca.openvitals.domain.preferences.ActivityWeekMode

data class DashboardQuery(
    val date: LocalDate = LocalDate.now(),
    val sleepWindow: SleepWindow = SleepWindow.Default,
    val activityWeekMode: ActivityWeekMode = ActivityWeekMode.MONDAY_TO_SUNDAY,
    val visibleMetrics: Set<DashboardMetric> = DashboardMetric.entries.toSet(),
    val includeHistoricalBaselines: Boolean = true,
    val includeWeeklyTrainingSignals: Boolean = true,
    /**
     * The series a tile's chart needs on top of its day's figure. Empty unless
     * a tile is drawn at a size that shows the chart: each one costs reads the
     * small tile does not make.
     */
    val tileDetails: Set<DashboardTileDetail> = emptySet(),
)

/** A series behind one dashboard tile's chart. Read with the tile's own metric. */
enum class DashboardTileDetail(val metric: DashboardMetric) {
    /** The day's running step total, with distance and active calories where they are readable. */
    STEPS_INTRADAY(DashboardMetric.STEPS),

    /** Hydration for the seven days ending on the day shown. */
    HYDRATION_WEEK(DashboardMetric.HYDRATION),
}

enum class DashboardMetric {
    STEPS,
    DISTANCE,
    CALORIES_OUT,
    ACTIVE_CALORIES,
    FLOORS,
    ELEVATION,
    WHEELCHAIR_PUSHES,
    WORKOUT,
    SLEEP,
    HYDRATION,
    CALORIES_IN,
    PROTEIN,
    CARBS,
    FAT,
    CAFFEINE,
    WEIGHT,
    HEIGHT,
    BMI,
    FFMI,
    BODY_FAT,
    LEAN_MASS,
    BMR,
    BONE_MASS,
    BODY_WATER_MASS,
    AVG_HEART_RATE,
    RESTING_HEART_RATE,
    HRV,
    BLOOD_PRESSURE,
    SPO2,
    VO2_MAX,
    RESPIRATORY_RATE,
    BODY_TEMPERATURE,
    BLOOD_GLUCOSE,
    SKIN_TEMPERATURE,
    WEEKLY_CARDIO_LOAD,
    INTENSITY_MINUTES,
    MINDFULNESS,
    CYCLE,
}
