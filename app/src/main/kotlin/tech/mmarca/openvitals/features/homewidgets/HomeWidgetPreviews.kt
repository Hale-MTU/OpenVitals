package tech.mmarca.openvitals.features.homewidgets

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tech.mmarca.healthcalculations.insights.BodyEnergyBucketState
import tech.mmarca.healthcalculations.insights.BodyEnergyConfidence
import tech.mmarca.healthcalculations.insights.BodyEnergyPrimaryInfluence
import tech.mmarca.healthcalculations.insights.BodyEnergyTimeline
import tech.mmarca.healthcalculations.insights.BodyEnergyTimelinePoint
import tech.mmarca.healthcalculations.insights.CardioLoadConfidence
import tech.mmarca.healthcalculations.insights.SleepScoreConfidence
import tech.mmarca.healthcalculations.insights.SleepScoreEstimate
import tech.mmarca.healthcalculations.insights.calculateDailyReadiness
import tech.mmarca.healthcalculations.model.DashboardWeeklyCardioLoad
import tech.mmarca.healthcalculations.model.DashboardWeeklyCardioLoadTargetSource
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.openvitals.BuildConfig
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.model.CustomHydrationDrink
import tech.mmarca.openvitals.domain.model.DashboardData
import tech.mmarca.openvitals.domain.model.DashboardMetric
import tech.mmarca.openvitals.domain.model.toDaySignals
import tech.mmarca.openvitals.domain.preferences.UnitQuantity
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId

/*
 * What the launcher's widget picker shows for each widget, on Android 15 and later: the widget's
 * own content drawn from made-up sample values, never the user's data. The samples go through
 * the snapshot builders a placed widget uses, so the preview reads in the user's language and
 * units. Older Android shows the app icon there.
 */

/** Made-up values for the previews: a plausible day, the same for everyone. */
internal object HomeWidgetPreviewSamples {

    private const val SLEEP_MINUTES = 7L * 60 + 32

    fun dashboardData(today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): DashboardData {
        val wake = today.atTime(6, 45).atZone(zone).toInstant()
        val bedtime = wake.minus(Duration.ofMinutes(SLEEP_MINUTES))
        return DashboardData(
            date = today,
            steps = 8_214,
            distanceMeters = 6_120.0,
            hydrationLiters = 1.6,
            restingHeartRateBpm = 57,
            restingHeartRateBaselineBpm = 59,
            hrvRmssdMs = 48.0,
            hrvBaselineRmssdMs = 44.0,
            hrvSampleCount = 24,
            sleep = SleepData(
                id = "preview",
                startTime = bedtime,
                endTime = wake,
                durationMs = Duration.ofMinutes(SLEEP_MINUTES).toMillis(),
                source = "preview",
            ),
            sleepScore = SleepScoreEstimate(
                score = 84,
                confidence = SleepScoreConfidence.HIGH,
                sleepDurationMinutes = SLEEP_MINUTES.toDouble(),
                timeInBedMinutes = SLEEP_MINUTES + 18.0,
                sleepEfficiencyPercent = 96.0,
            ),
            weeklyCardioLoad = DashboardWeeklyCardioLoad(
                currentScore = 212,
                targetScore = 300,
                todayScore = 38,
                confidence = CardioLoadConfidence.HIGH,
                targetSource = DashboardWeeklyCardioLoadTargetSource.RECENT_HISTORY,
            ),
            loadedMetrics = setOf(
                DashboardMetric.STEPS,
                DashboardMetric.DISTANCE,
                DashboardMetric.HYDRATION,
                DashboardMetric.RESTING_HEART_RATE,
                DashboardMetric.HRV,
                DashboardMetric.SLEEP,
                DashboardMetric.WEEKLY_CARDIO_LOAD,
            ),
        )
    }

    /** Charged overnight, drained through the day: the curve the widget draws. */
    fun bodyEnergy(today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): BodyEnergyTimeline {
        val scores = listOf(
            41, 44, 48, 53, 58, 63, 68, 72, 76, 80, 83, 85, 86, 84, 81, 79, 77, 74, 72, 70, 69, 67, 65, 64,
        )
        val start = today.atStartOfDay(zone).toInstant()
        return BodyEnergyTimeline(
            date = today,
            startScore = scores.first(),
            currentScore = scores.last(),
            charged = 45,
            drained = 22,
            points = scores.mapIndexed { index, score ->
                BodyEnergyTimelinePoint(
                    time = start.plus(Duration.ofMinutes(40L * index)),
                    score = score,
                    delta = 0.0,
                    state = BodyEnergyBucketState.REST,
                    confidence = BodyEnergyConfidence.HIGH,
                    charge = 0.0,
                    intensityDrain = 0.0,
                    activityEnergyDrain = 0.0,
                    basalDrain = 0.0,
                    stressDrain = 0.0,
                    recoveryDebtDrain = 0.0,
                    primaryInfluence = BodyEnergyPrimaryInfluence.STEADY,
                )
            },
            confidence = BodyEnergyConfidence.HIGH,
            confidenceReason = "preview",
        )
    }

    fun drink(context: Context): CustomHydrationDrink = CustomHydrationDrink(
        id = PREVIEW_DRINK_ID,
        name = context.getString(R.string.hydration_catalog_section_water),
        volumeMilliliters = 250.0,
    )

    fun cycle(today: LocalDate): HomeCycleSnapshot = HomeCycleSnapshot(
        status = HomeCycleWidgetState.StatusAvailable,
        cycleStart = today.minusDays(13),
        loggedToday = true,
    )

    /** Two doses taken in the morning, one due at lunch and one at night, seen late in the morning. */
    fun medications(today: LocalDate): HomeMedicationsSnapshot = HomeMedicationsSnapshot(
        date = today,
        inUse = true,
        groups = listOf(
            HomeMedicationGroup(LocalTime.of(8, 0), open = 0, taken = 2, skipped = 0),
            HomeMedicationGroup(LocalTime.of(13, 0), open = 1, taken = 0, skipped = 0),
            HomeMedicationGroup(LocalTime.of(21, 0), open = 1, taken = 0, skipped = 0),
        ),
    )

    /** The medications preview is drawn as at this time, whenever it is published: a next dose, no missed one. */
    val medicationsSeenAt: LocalTime = LocalTime.of(11, 30)

    private const val PREVIEW_DRINK_ID = "preview"
}

internal fun previewMetricSnapshot(context: Context, unitFormatter: UnitFormatter, today: LocalDate): HomeMetricWidgetSnapshot =
    buildMetricWidgetSnapshot(context, DashboardWidgetId.STEPS, HomeWidgetPreviewSamples.dashboardData(today), unitFormatter)

internal fun previewDailyReadinessSnapshot(context: Context, today: LocalDate): HomeMetricWidgetSnapshot =
    buildDailyReadinessSnapshot(
        context,
        calculateDailyReadiness(HomeWidgetPreviewSamples.dashboardData(today).toDaySignals()),
        today,
    )

internal fun previewBodyEnergySnapshot(context: Context, today: LocalDate): HomeMetricWidgetSnapshot =
    buildBodyEnergySnapshot(context, HomeWidgetPreviewSamples.bodyEnergy(today), today)

internal fun previewTodayVitalsSnapshot(context: Context, unitFormatter: UnitFormatter, today: LocalDate): HomeMetricWidgetSnapshot {
    val data = HomeWidgetPreviewSamples.dashboardData(today)
    return buildTodayVitalsSnapshot(
        context = context,
        data = data,
        unitFormatter = unitFormatter,
        readinessInsight = calculateDailyReadiness(data.toDaySignals()),
        bodyEnergyTimeline = HomeWidgetPreviewSamples.bodyEnergy(today),
    )
}

internal fun previewQuickBeverageSnapshot(context: Context, unitFormatter: UnitFormatter): HomeQuickBeverageSnapshot {
    val drink = HomeWidgetPreviewSamples.drink(context)
    return quickBeverageSnapshot(context, drink.id, drink, unitFormatter)
}

private fun previewUnitFormatter(context: Context): UnitFormatter =
    EntryPointAccessors.fromApplication(context.applicationContext, HomeQuickBeverageWidgetEntryPoint::class.java)
        .unitFormatter()

internal suspend fun GlanceAppWidget.provideMetricPreview(context: Context): Nothing {
    val snapshot = previewMetricSnapshot(context, previewUnitFormatter(context), LocalDate.now())
    provideContent { HomeMetricWidgetContent(snapshot = snapshot) }
}

internal suspend fun GlanceAppWidget.provideDailyReadinessPreview(context: Context): Nothing {
    val snapshot = previewDailyReadinessSnapshot(context, LocalDate.now())
    provideContent { HomeMetricWidgetContent(snapshot = snapshot) }
}

internal suspend fun GlanceAppWidget.provideBodyEnergyPreview(context: Context): Nothing {
    val snapshot = previewBodyEnergySnapshot(context, LocalDate.now())
    provideContent { HomeBodyEnergyContent(snapshot = snapshot) }
}

internal suspend fun GlanceAppWidget.provideTodayVitalsPreview(context: Context): Nothing {
    val snapshot = previewTodayVitalsSnapshot(context, previewUnitFormatter(context), LocalDate.now())
    provideContent { HomeTodayVitalsContent(snapshot = snapshot) }
}

internal suspend fun GlanceAppWidget.provideQuickBeveragePreview(context: Context, oneTap: Boolean): Nothing {
    val snapshot = previewQuickBeverageSnapshot(context, previewUnitFormatter(context))
    provideContent {
        if (oneTap) HomeQuickBeverageOneTapWidgetContent(snapshot = snapshot) else HomeQuickBeverageWidgetContent(snapshot = snapshot)
    }
}

internal suspend fun GlanceAppWidget.provideCyclePreview(): Nothing {
    val snapshot = HomeWidgetPreviewSamples.cycle(LocalDate.now())
    provideContent { HomeCycleWidgetContent(concealed = false, snapshot = snapshot) }
}

internal suspend fun GlanceAppWidget.provideMedicationsPreview(): Nothing {
    val today = LocalDate.now()
    val snapshot = HomeWidgetPreviewSamples.medications(today)
    provideContent { HomeMedicationsWidgetContent(snapshot = snapshot, now = today.atTime(HomeWidgetPreviewSamples.medicationsSeenAt)) }
}

internal suspend fun GlanceAppWidget.provideStartActivityPreview(): Nothing =
    provideContent { HomeStartActivityWidgetContent() }

/**
 * Hands the previews to the launcher at app start, once per app version, language and units: the
 * platform keeps them across restarts and limits how often an app may set one, so a widget whose
 * set was refused is tried again at the next start.
 */
@Singleton
class HomeWidgetPreviewPublisher @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val unitFormatter: UnitFormatter,
) {
    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        HomeWidgetScope.launch {
            try {
                publish()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (t: Throwable) {
                Log.w(HomeWidgetLogTag, "Widget previews not set", t)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private suspend fun publish() {
        val key = homeWidgetPreviewKey(
            versionCode = BuildConfig.VERSION_CODE.toLong(),
            languageTag = context.resources.configuration.locales[0].toLanguageTag(),
            units = listOf(UnitQuantity.DISTANCE, UnitQuantity.HYDRATION).joinToString(",") { unitFormatter.unitSystem(it).name },
        )
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val manager = GlanceAppWidgetManager(context)
        var refused = 0
        for (receiver in HomeWidgetReceivers + StaticHomeWidgetReceivers) {
            if (stored.getString(receiver.name, null) == key) continue
            @Suppress("UNCHECKED_CAST")
            val result = manager.setWidgetPreviews(receiver.kotlin as KClass<out GlanceAppWidgetReceiver>)
            if (result == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS) {
                stored.edit { putString(receiver.name, key) }
            } else {
                refused++
            }
        }
        if (refused > 0) Log.i(HomeWidgetLogTag, "Widget previews: $refused refused, retried at the next start")
    }

    private companion object {
        const val PREFS = "home_widget_previews"
    }
}

/** What a published preview was drawn for; a change of any part draws them again. */
internal fun homeWidgetPreviewKey(versionCode: Long, languageTag: String, units: String): String =
    "$versionCode|$languageTag|$units"
