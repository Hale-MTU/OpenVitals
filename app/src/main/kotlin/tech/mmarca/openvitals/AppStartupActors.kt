package tech.mmarca.openvitals

import androidx.lifecycle.LifecycleObserver
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openvitals.core.performance.ReminderRestoreBootstrap
import tech.mmarca.openvitals.data.mirror.sync.MirrorSyncTriggers
import tech.mmarca.openvitals.data.repository.SyncedRecordOriginRepository
import tech.mmarca.openvitals.features.homewidgets.HomeWidgetPreviewPublisher
import tech.mmarca.openvitals.features.homewidgets.HomeWidgetRefreshScheduler
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportWorkController

/**
 * What the app starts at every process start that the first screen does not wait for.
 *
 * The Application asks for this through `dagger.Lazy` and builds it on a background
 * thread. As plain injected fields, they once pulled about 70 graph types into
 * `super.onCreate()` on the main thread, with a handler thread, ten preference
 * stores and a file read among them.
 */
@Singleton
class AppStartupActors @Inject constructor(
    private val reminderRestoreBootstrap: ReminderRestoreBootstrap,
    private val syncedRecordOriginRepository: SyncedRecordOriginRepository,
    private val homeWidgetRefreshScheduler: HomeWidgetRefreshScheduler,
    private val homeWidgetPreviewPublisher: HomeWidgetPreviewPublisher,
    private val appleHealthImportWorkController: AppleHealthImportWorkController,
    private val openWatchLink: tech.mmarca.openvitals.openwatch.OpenWatchLink,
    private val medicationsWidgetUpdater: tech.mmarca.openvitals.features.homewidgets.HomeMedicationsWidgetUpdater,
    private val mirrorSyncTriggers: MirrorSyncTriggers,
    private val homeWidgetAppRefresher: tech.mmarca.openvitals.features.homewidgets.HomeWidgetAppRefresher,
) {
    /** [observeProcessLifecycle] must add its observer on the main thread. This runs off it. */
    fun start(observeProcessLifecycle: (LifecycleObserver) -> Unit) {
        observeProcessLifecycle(reminderRestoreBootstrap)
        // The local copy of Health Connect is pulled each time the app comes to the foreground, and hourly.
        observeProcessLifecycle(mirrorSyncTriggers)
        mirrorSyncTriggers.schedule()
        // Synced records show their original source app.
        syncedRecordOriginRepository.warmOverlay()
        // Widgets placed before this schedule existed, or a missed onEnabled.
        homeWidgetRefreshScheduler.reconcile()
        // While the app is in use the widgets follow it: on coming to the front and on each pull.
        observeProcessLifecycle(homeWidgetAppRefresher)
        homeWidgetAppRefresher.start()
        // The widget picker's previews, once per version, language and units (Android 15+).
        homeWidgetPreviewPublisher.start()
        // A health export copied for an analysis the user never finished.
        appleHealthImportWorkController.clearAbandonedStagedExport()
        // OpenLink to OpenWatch: bound while in the foreground or recording.
        openWatchLink.start()
        // A dose logged anywhere shows on a placed medications widget.
        medicationsWidgetUpdater.start()
    }
}
