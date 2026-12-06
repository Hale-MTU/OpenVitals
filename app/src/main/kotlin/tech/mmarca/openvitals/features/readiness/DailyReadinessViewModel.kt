package tech.mmarca.openvitals.features.readiness

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.healthcalculations.insights.BodyEnergyTimeline
import tech.mmarca.healthcalculations.insights.DailyReadinessGoalInputs
import tech.mmarca.healthcalculations.insights.DailyReadinessInsight
import tech.mmarca.healthcalculations.insights.MetricDailyGoalKey
import tech.mmarca.healthcalculations.insights.calculateDailyReadiness
import tech.mmarca.healthcalculations.model.DatePeriod
import tech.mmarca.healthcalculations.preferences.SleepWindow
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.HealthDataWriteEpoch
import tech.mmarca.openvitals.core.performance.LoadCoordinator
import tech.mmarca.openvitals.core.performance.ResumeFreshness
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.data.repository.contract.BodyEnergyCalibrationPreferences
import tech.mmarca.openvitals.data.repository.contract.BodyEnergyRepository
import tech.mmarca.openvitals.data.repository.contract.BodyEnergyTimelineQuery
import tech.mmarca.openvitals.data.repository.contract.DailyGoalPreferences
import tech.mmarca.openvitals.data.repository.contract.HydrationGoalPreferences
import tech.mmarca.openvitals.data.repository.contract.PeriodPreferences
import tech.mmarca.openvitals.data.repository.contract.SleepWindowPreferences
import tech.mmarca.openvitals.domain.model.DashboardData
import tech.mmarca.openvitals.domain.model.DashboardMetric
import tech.mmarca.openvitals.domain.model.DashboardQuery
import tech.mmarca.openvitals.domain.model.RefreshMode
import tech.mmarca.openvitals.domain.model.toDaySignals
import tech.mmarca.openvitals.domain.preferences.ActivityWeekMode
import tech.mmarca.openvitals.domain.usecase.LoadDashboardDayUseCase
import tech.mmarca.openvitals.healthconnect.withHealthConnectReadOutcome

@Immutable
data class DailyReadinessUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val data: DashboardData? = null,
    val insight: DailyReadinessInsight? = null,
    val goals: DailyReadinessGoalInputs = DailyReadinessGoalInputs(),
    val isLoading: Boolean = true,
    val error: ScreenError? = null,
    val sleepWindow: SleepWindow = SleepWindow.Default,
    val activityWeekMode: ActivityWeekMode = ActivityWeekMode.MONDAY_TO_SUNDAY,
)

@HiltViewModel
class DailyReadinessViewModel @Inject constructor(
    private val loadDashboardDayUseCase: LoadDashboardDayUseCase,
    private val periodPreferences: PeriodPreferences,
    private val sleepWindowPreferences: SleepWindowPreferences,
    private val dailyGoalPreferences: DailyGoalPreferences,
    private val hydrationGoalPreferences: HydrationGoalPreferences,
    private val calibrationPreferences: BodyEnergyCalibrationPreferences,
    // Loaded beside the dashboard day: readiness needs the measured battery.
    private val bodyEnergyRepository: BodyEnergyRepository,
    private val mirrorSync: MirrorSync? = null,
    // With both, a resume keeps a recent day; without, every resume reloads.
    private val writeEpoch: HealthDataWriteEpoch? = null,
    private val preferencesRepository: PreferencesRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DailyReadinessUiState(
            goals = dailyReadinessGoals(dailyGoalPreferences, hydrationGoalPreferences),
            sleepWindow = sleepWindowPreferences.sleepWindow,
            activityWeekMode = periodPreferences.activityWeekMode,
        )
    )
    val uiState: StateFlow<DailyReadinessUiState> = _uiState.asStateFlow()
    private val loadCoordinator = LoadCoordinator()
    private var userPinnedPastDay = false
    private val resumeFreshness = if (writeEpoch != null && preferencesRepository != null) {
        ResumeFreshness({ writeEpoch.value + preferencesRepository.changeEpoch })
    } else {
        null
    }

    init {
        observeMirror()
        load(_uiState.value.selectedDate)
    }

    /** A pull of the local copy brought something new: the day on screen is read again from it. */
    private fun observeMirror() {
        val sync = mirrorSync ?: return
        viewModelScope.launch {
            sync.dataChanged.collect { load(_uiState.value.selectedDate) }
        }
    }

    fun refresh() {
        load(_uiState.value.selectedDate, RefreshMode.FORCE)
    }

    fun refreshPreferences() {
        val sleepWindow = sleepWindowPreferences.sleepWindow
        val activityWeekMode = periodPreferences.activityWeekMode
        val goals = dailyReadinessGoals(dailyGoalPreferences, hydrationGoalPreferences)
        val current = _uiState.value
        if (
            current.sleepWindow != sleepWindow ||
            current.activityWeekMode != activityWeekMode ||
            current.goals != goals
        ) {
            _uiState.value = current.copy(
                sleepWindow = sleepWindow,
                activityWeekMode = activityWeekMode,
                goals = goals,
                insight = current.data?.let { data -> calculateDailyReadiness(data.toDaySignals(), goals) },
            )
            if (
                current.sleepWindow != sleepWindow ||
                current.activityWeekMode != activityWeekMode
            ) {
                load(current.selectedDate)
            }
        }
    }

    fun resumeCurrentDay() {
        refreshPreferences()
        // A return to today reloads unless this app changed nothing since a recent load:
        // see [ResumeFreshness]. Other apps' writes arrive through the copy's pull.
        if (!userPinnedPastDay) {
            val today = LocalDate.now()
            if (_uiState.value.selectedDate == today && resumeFreshness?.isFresh(today) == true) return
            load(today)
        }
    }

    fun previousDay() {
        val date = _uiState.value.selectedDate.minusDays(1)
        userPinnedPastDay = date.isBefore(LocalDate.now())
        load(date)
    }

    fun nextDay() {
        val today = LocalDate.now()
        val next = _uiState.value.selectedDate.plusDays(1)
        if (!next.isAfter(today)) {
            userPinnedPastDay = next.isBefore(today)
            load(next)
        }
    }

    fun selectDate(date: LocalDate) {
        val today = LocalDate.now()
        val clampedDate = date.coerceAtMost(today)
        userPinnedPastDay = clampedDate.isBefore(today)
        load(clampedDate)
    }

    fun load(date: LocalDate, refreshMode: RefreshMode = RefreshMode.NORMAL) {
        val clampedDate = date.coerceAtMost(LocalDate.now())
        // Taken before the first read, so a change during the load counts.
        val freshnessStamp = resumeFreshness?.begin(clampedDate)
        loadCoordinator.launch(viewModelScope) load@{
            val sleepWindow = sleepWindowPreferences.sleepWindow
            val activityWeekMode = periodPreferences.activityWeekMode
            val goals = dailyReadinessGoals(dailyGoalPreferences, hydrationGoalPreferences)
            _uiState.value = _uiState.value.copy(
                selectedDate = clampedDate,
                goals = goals,
                sleepWindow = sleepWindow,
                activityWeekMode = activityWeekMode,
                isLoading = true,
                error = null,
            )
            runCatching {
                withHealthConnectReadOutcome {
                    loadDashboardDayUseCase(
                        DashboardQuery(
                            date = clampedDate,
                            sleepWindow = sleepWindow,
                            activityWeekMode = activityWeekMode,
                            visibleMetrics = DailyReadinessMetrics,
                        )
                    )
                }
            }
                .onSuccess { read ->
                    if (!isCurrent) return@load
                    val data = read.value.copy(
                        bodyEnergyTimeline = loadBodyEnergyTimeline(clampedDate, refreshMode),
                    )
                    if (!isCurrent) return@load
                    _uiState.value = _uiState.value.copy(
                        data = data,
                        insight = calculateDailyReadiness(data.toDaySignals(), goals),
                        isLoading = false,
                    )
                    // A read Health Connect skipped or refused is not worth keeping on a resume.
                    if (freshnessStamp != null && !read.degraded) resumeFreshness.settle(freshnessStamp)
                }
                .onFailure { error ->
                    if (!isCurrent) return@load
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = error.toScreenError(R.string.screen_error_generic),
                    )
                }
        }
    }

    /** The measured battery for [date], or null. Best-effort, and skipped before setup completes. */
    private suspend fun loadBodyEnergyTimeline(
        date: LocalDate,
        refreshMode: RefreshMode,
    ): BodyEnergyTimeline? {
        if (!calibrationPreferences.bodyEnergyCalibration().setupCompleted) return null
        return runCatching {
            bodyEnergyRepository.loadTimeline(
                BodyEnergyTimelineQuery(
                    period = DatePeriod(date, date),
                    range = TimeRange.DAY,
                    refreshMode = refreshMode,
                )
            ).latestDay
        }.getOrNull()
    }
}

private val DailyReadinessMetrics = setOf(
    DashboardMetric.SLEEP,
    DashboardMetric.WORKOUT,
    DashboardMetric.AVG_HEART_RATE,
    DashboardMetric.RESTING_HEART_RATE,
    DashboardMetric.HRV,
    DashboardMetric.BODY_TEMPERATURE,
    DashboardMetric.SKIN_TEMPERATURE,
    DashboardMetric.WEEKLY_CARDIO_LOAD,
    DashboardMetric.INTENSITY_MINUTES,
    DashboardMetric.HYDRATION,
    DashboardMetric.CALORIES_IN,
    DashboardMetric.PROTEIN,
    DashboardMetric.CARBS,
    DashboardMetric.FAT,
    DashboardMetric.MINDFULNESS,
)

private fun dailyReadinessGoals(
    goals: DailyGoalPreferences,
    hydration: HydrationGoalPreferences,
): DailyReadinessGoalInputs =
    DailyReadinessGoalInputs(
        stepsGoal = goals.dailyGoalFor(MetricDailyGoalKey.STEPS),
        hydrationLitersGoal = hydration.hydrationDailyGoalLiters,
        activeMinutesGoal = goals.dailyGoalFor(MetricDailyGoalKey.ACTIVE_CALORIES_KCAL) / 10.0,
    )
