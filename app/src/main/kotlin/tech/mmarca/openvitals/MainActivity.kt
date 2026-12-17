package tech.mmarca.openvitals

import android.content.ContentResolver
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import javax.inject.Provider
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryType
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingController
import tech.mmarca.openvitals.features.manualentry.activity.recording.LocalRecordingAction
import tech.mmarca.openvitals.features.manualentry.activity.recording.LocalRecordingActivityTypeExtra
import tech.mmarca.openvitals.features.manualentry.activity.recording.LocalRecordingConfirmation
import tech.mmarca.openvitals.features.manualentry.activity.recording.LocalRecordingConsent
import tech.mmarca.openvitals.features.manualentry.activity.recording.localRecordingAction
import tech.mmarca.openvitals.features.manualentry.activity.recording.localRecordingActivityType
import tech.mmarca.openvitals.features.manualentry.activity.recording.recorderDeviceUnlocked
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.preferences.AppThemeMode
import tech.mmarca.openvitals.domain.preferences.isDarkTheme
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability
import tech.mmarca.openvitals.data.repository.contract.HealthRepository
import tech.mmarca.openvitals.data.repository.contract.ScreenshotPreferences
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.ui.components.AppLockGate
import tech.mmarca.openvitals.ui.components.LocalChartAggregationMode
import tech.mmarca.openvitals.navigation.AppNavigation
import tech.mmarca.openvitals.navigation.ExternalRouteImportRequest
import tech.mmarca.openvitals.navigation.EXTRA_OPENVITALS_ROUTE
import java.time.LocalDate
import tech.mmarca.openvitals.navigation.Screen
import tech.mmarca.openvitals.sharing.contract.DataSharingContract
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme
import java.util.Locale
import tech.mmarca.openvitals.ui.components.AppBarState
import tech.mmarca.openvitals.ui.components.LocalAppBarState
import tech.mmarca.openvitals.ui.components.SecureWindow

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject lateinit var preferencesRepository: PreferencesRepository
    @Inject lateinit var screenshotPreferences: ScreenshotPreferences
    @Inject lateinit var healthRepository: HealthRepository
    @Inject lateinit var unitFormatter: UnitFormatter
    @Inject lateinit var dateTimeFormatterProvider: DateTimeFormatterProvider

    @Inject lateinit var activityRecorder: Provider<ActivityRecordingController>

    private data class PendingRecordingControl(val consent: LocalRecordingConsent, val type: ActivityEntryType?)
    private var pendingRecordingControl by mutableStateOf<PendingRecordingControl?>(null)

    private var nextRouteImportRequestId = 0L
    private var routeImportRequest by mutableStateOf<ExternalRouteImportRequest?>(null)
    private var externalNavigationRoute by mutableStateOf<String?>(null)
    private var startDestination by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (redirectHealthConnectOnboardingIfNeeded(intent)) {
            return
        }
        enableEdgeToEdge()
        // A recreated Activity (rotation, language change, process restore) still holds the
        // launch intent, and its back stack comes back on its own. Applying the intent again
        // pushed a second copy of a widget's screen, and re-ran a file import over the user's
        // edits and their unsaved recording draft.
        if (savedInstanceState == null) {
            handleEntryIntent(intent)
        }

        setContent {
            val appThemeMode by preferencesRepository.appThemeModeFlow.collectAsStateWithLifecycle()
            val dynamicColor by preferencesRepository.dynamicColorFlow.collectAsStateWithLifecycle()
            val appLockEnabled by preferencesRepository.appLockEnabledFlow.collectAsStateWithLifecycle()
            val blockScreenshots by screenshotPreferences.blockScreenshotsFlow.collectAsStateWithLifecycle()
            val appDarkTheme = appThemeMode.isDarkTheme(isSystemInDarkTheme())

            if (blockScreenshots) SecureWindow()

            LaunchedEffect(appDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        lightScrim = Color.TRANSPARENT,
                        darkScrim = Color.TRANSPARENT,
                        detectDarkMode = { appDarkTheme },
                    ),
                    navigationBarStyle = SystemBarStyle.auto(
                        lightScrim = Color.TRANSPARENT,
                        darkScrim = Color.TRANSPARENT,
                        detectDarkMode = { appDarkTheme },
                    ),
                )
            }

            OpenVitalsTheme(
                themeMode = appThemeMode,
                dynamicColor = dynamicColor,
            ) {
                val resolvedStartDestination = startDestination ?: run {
                    if (
                        preferencesRepository.onboardingDone &&
                        healthRepository.availability() == HealthConnectAvailability.AVAILABLE
                    ) {
                        Screen.Dashboard.route
                    } else {
                        Screen.Onboarding.route
                    }
                }.also { destination ->
                    if (startDestination == null) {
                        startDestination = destination
                    }
                }
                val unitSystem by preferencesRepository.unitSystemFlow.collectAsStateWithLifecycle()
                val appLanguage by preferencesRepository.appLanguageFlow.collectAsStateWithLifecycle()
                // The "Aggregate charts" setting rides a CompositionLocal to the intraday charts.
                val chartAggregationMode by preferencesRepository.chartAggregationModeFlow
                    .collectAsStateWithLifecycle()

                val rememberedAppBarState = remember { AppBarState() }

                LaunchedEffect(appLanguage) {
                    AppCompatDelegate.setApplicationLocales(appLanguage.toLocaleListCompat())
                }

                CompositionLocalProvider(
                    LocalChartAggregationMode provides chartAggregationMode,
                    // Where each screen declares what it wants in the app bar.
                    LocalAppBarState provides rememberedAppBarState,
                ) {
                    AppLockGate(
                        enabled = appLockEnabled,
                        unlockedOverlay = {
                            pendingRecordingControl?.let { request ->
                                LocalRecordingConfirmation(
                                    request.consent.action,
                                    request.type?.labelRes,
                                    onConfirm = { confirmRecordingControl(request) },
                                    onCancel = ::cancelRecordingControl,
                                )
                            }
                        },
                    ) {
                        AppNavigation(
                            unitFormatter = unitFormatter,
                            dateTimeFormatterProvider = dateTimeFormatterProvider,
                            startDestination = resolvedStartDestination,
                            appThemeMode = appThemeMode,
                            routeImportRequest = routeImportRequest,
                            externalNavigationRoute = externalNavigationRoute,
                            onRouteImportRequestHandled = { requestId ->
                                if (routeImportRequest?.id == requestId) {
                                    routeImportRequest = null
                                }
                            },
                            onExternalNavigationHandled = {
                                externalNavigationRoute = null
                            },
                            onOnboardingComplete = {
                                preferencesRepository.onboardingDone = true
                                startDestination = Screen.Dashboard.route
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (redirectHealthConnectOnboardingIfNeeded(intent)) {
            return
        }
        handleEntryIntent(intent)
    }

    override fun onStop() {
        cancelRecordingControl()
        super.onStop()
    }

    private fun handleEntryIntent(intent: Intent) {
        cancelRecordingControl()
        val action = intent.localRecordingAction
        if (action == null) {
            updateRouteImportRequest(intent)
            updateExternalNavigationRoute(intent)
            return
        }
        if (!recorderDeviceUnlocked() || !preferencesRepository.activityRecordingPreferences().localControlEnabled) return
        val type = if (action == LocalRecordingAction.START) {
            runCatching { intent.getStringExtra(LocalRecordingActivityTypeExtra) }.getOrNull()
                ?.let(::localRecordingActivityType) ?: return
        } else null
        val recorder = activityRecorder.get()
        if (!recorder.allowsLocalControl(action)) return
        pendingRecordingControl = PendingRecordingControl(
            LocalRecordingConsent(action, recorder.controlToken, SystemClock.elapsedRealtime()),
            type,
        )
    }

    private fun confirmRecordingControl(request: PendingRecordingControl) {
        if (pendingRecordingControl !== request) return
        pendingRecordingControl = null
        val recorder = activityRecorder.get()
        val action = request.consent.action
        if (!request.consent.confirm(
                enabled = preferencesRepository.activityRecordingPreferences().localControlEnabled,
                unlocked = recorderDeviceUnlocked() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
                currentToken = recorder.controlToken,
                nowMillis = SystemClock.elapsedRealtime(),
            ) || !recorder.allowsLocalControl(action)
        ) return
        when (action) {
            LocalRecordingAction.START -> externalNavigationRoute = Screen.ActivityEntry.createRoute(
                mode = Screen.ActivityEntryMode.RECORD,
                activityTypeId = checkNotNull(request.type).id,
            )
            LocalRecordingAction.FINISH -> {
                recorder.finishForReview()
                externalNavigationRoute = Screen.ActivityEntry.createRoute()
            }
            LocalRecordingAction.MARKER -> recorder.addLocalControlMarker()
        }
    }

    private fun cancelRecordingControl() {
        pendingRecordingControl?.consent?.cancel()
        pendingRecordingControl = null
    }

    private fun redirectHealthConnectOnboardingIfNeeded(intent: Intent?): Boolean {
        if (intent?.isHealthConnectOnboardingIntent() != true) return false
        startActivity(
            Intent(this, HealthConnectOnboardingActivity::class.java).apply {
                action = intent.action
                data = intent.data
                putExtras(intent)
            },
        )
        finish()
        return true
    }

    private fun updateRouteImportRequest(intent: Intent?) {
        val uri = intent?.routeImportUri() ?: return
        routeImportRequest = ExternalRouteImportRequest(
            id = ++nextRouteImportRequestId,
            uri = uri,
        )
    }

    private fun updateExternalNavigationRoute(intent: Intent?) {
        externalNavigationRoute = intent?.openVitalsRoute()
            ?: intent?.dataSharingRoute()
    }
}

private fun Intent.isHealthConnectOnboardingIntent(): Boolean {
    val action = action ?: return false
    return action == "androidx.health.ACTION_SHOW_ONBOARDING" ||
        action == "android.health.connect.action.SHOW_ONBOARDING"
}

/** Another app asks to open the sharing settings, for example because sharing is off. */
internal fun Intent.dataSharingRoute(): String? =
    Screen.SettingsDataSharing.route.takeIf {
        action == DataSharingContract.ACTION_MANAGE_DATA_SHARING
    }

internal fun Intent.openVitalsRoute(): String? =
    getStringExtra(EXTRA_OPENVITALS_ROUTE)
        ?.let(::migratedOpenVitalsRoute)
        ?.takeIf(::isSupportedOpenVitalsRoute)

/**
 * The route a stored intent should open. A widget placed before the
 * readiness screen merged still carries the old route.
 */
internal fun migratedOpenVitalsRoute(route: String): String =
    if (route == LegacyDailyReadinessRoute) {
        Screen.BodyEnergyDetails.createRoute(LocalDate.now().toString())
    } else {
        route
    }

private const val LegacyDailyReadinessRoute = "daily_readiness"
private val FhirId = Regex("""[A-Za-z0-9\-.]{1,64}""")

internal fun isSupportedOpenVitalsRoute(route: String): Boolean {
    if (route == Screen.Dashboard.route) return true
    if (route == Screen.ActivityEntry.createRoute()) return true
    // The start-activity widget: what the dashboard's "Start workout" opens.
    if (route == Screen.ActivityEntry.createRoute(mode = Screen.ActivityEntryMode.RECORD)) return true
    if (route == Screen.HydrationEntry.route) return true
    if (route == Screen.FoodEntry.route) return true
    // A medication reminder opens the day's doses.
    if (route == Screen.Medications.route) return true
    // The cycle widget asks what to log today; a dated route would go stale after midnight.
    // Widgets drawn before the chooser existed still carry the day-log route.
    if (route == Screen.CycleEntryChooser.route || route == Screen.CycleEntry.route) return true
    // A visit reminder opens its planned visit. Only a visit typed in this app, and only a FHIR id.
    if (route.startsWith(Screen.MedicalRecordDetail.ManualVisitRoutePrefix)) {
        return FhirId.matches(Uri.decode(route.removePrefix(Screen.MedicalRecordDetail.ManualVisitRoutePrefix)))
    }
    val hydrationDrinkLogPrefix = "manual_entry/hydration/log/"
    if (route.startsWith(hydrationDrinkLogPrefix)) {
        return Uri.decode(route.removePrefix(hydrationDrinkLogPrefix)).isNotBlank()
    }
    val bodyEnergyPrefix = "daily_readiness/body_energy/"
    if (route.startsWith(bodyEnergyPrefix)) {
        // Parsed strictly: a lenient parse rolls `2026-13-45` into 2027.
        return runCatching {
            LocalDate.parse(Uri.decode(route.removePrefix(bodyEnergyPrefix)))
        }.isSuccess
    }
    val metricPrefix = "metric/"
    if (!route.startsWith(metricPrefix)) return false
    val metricId = Uri.decode(route.removePrefix(metricPrefix))
    return runCatching { DashboardWidgetId.valueOf(metricId) }.isSuccess
}

private fun Intent.routeImportUri(): Uri? {
    val uri = when (action) {
        Intent.ACTION_VIEW -> data
        Intent.ACTION_SEND -> streamUri()
        Intent.ACTION_SEND_MULTIPLE -> streamUris().firstOrNull { uri ->
            isSupportedRouteImport(uri, type)
        } ?: streamUris().firstOrNull()
        else -> null
    } ?: return null

    // Another app's intent picks this Uri. A file:// one could point at our own private
    // files, and a picker or a share never sends one: they send content://.
    return uri.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT && isSupportedRouteImport(it, type) }
}

private fun isSupportedRouteImport(uri: Uri, mimeType: String?): Boolean =
    mimeType?.lowercase(Locale.US)?.let { it in RouteImportMimeTypes } == true ||
        RouteImportExtensions.any { extension ->
            uri.toString().lowercase(Locale.US).contains(".$extension")
        }

private fun Intent.streamUri(): Uri? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(Intent.EXTRA_STREAM)
    }

private fun Intent.streamUris(): List<Uri> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
    } else {
        @Suppress("DEPRECATION")
        getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
    }

private val RouteImportMimeTypes = setOf(
    "application/gpx",
    "application/gpx+xml",
    "application/vnd.google-earth.kml+xml",
    "application/vnd.google-earth.kmz",
    "application/vnd.google-earth.kmz+xml",
    "application/vnd.ant.fit",
    "application/vnd.garmin.fit",
    "application/fit",
    "application/x-fit",
    "application/vnd.garmin.tcx+xml",
    "application/tcx+xml",
)

private val RouteImportExtensions = setOf("gpx", "kml", "kmz", "fit", "tcx")
