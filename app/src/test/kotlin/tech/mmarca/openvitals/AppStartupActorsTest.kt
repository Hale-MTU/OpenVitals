package tech.mmarca.openvitals

import androidx.lifecycle.LifecycleObserver
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openvitals.core.performance.ReminderRestoreBootstrap
import tech.mmarca.openvitals.data.mirror.sync.MirrorSyncTriggers
import tech.mmarca.openvitals.data.repository.SyncedRecordOriginRepository
import tech.mmarca.openvitals.features.homewidgets.HomeWidgetPreviewPublisher
import tech.mmarca.openvitals.features.homewidgets.HomeWidgetRefreshScheduler
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportWorkController

class AppStartupActorsTest {

    private val reminders = mockk<ReminderRestoreBootstrap>(relaxed = true)
    private val origins = mockk<SyncedRecordOriginRepository>(relaxed = true)
    private val widgets = mockk<HomeWidgetRefreshScheduler>(relaxed = true)
    private val widgetPreviews = mockk<HomeWidgetPreviewPublisher>(relaxed = true)
    private val appleHealth = mockk<AppleHealthImportWorkController>(relaxed = true)
    private val openWatch = mockk<tech.mmarca.openvitals.openwatch.OpenWatchLink>(relaxed = true)
    private val mirror = mockk<MirrorSyncTriggers>(relaxed = true)

    private val medicationsWidget = mockk<tech.mmarca.openvitals.features.homewidgets.HomeMedicationsWidgetUpdater>(relaxed = true)

    private val widgetsInApp = mockk<tech.mmarca.openvitals.features.homewidgets.HomeWidgetAppRefresher>(relaxed = true)

    private fun subject() = AppStartupActors(reminders, origins, widgets, widgetPreviews, appleHealth, openWatch, medicationsWidget, mirror, widgetsInApp)

    @Test
    fun `every actor is started once`() {
        subject().start {}

        verify(exactly = 1) { origins.warmOverlay() }
        verify(exactly = 1) { widgets.reconcile() }
        verify(exactly = 1) { widgetPreviews.start() }
        verify(exactly = 1) { appleHealth.clearAbandonedStagedExport() }
        verify(exactly = 1) { openWatch.start() }
        verify(exactly = 1) { medicationsWidget.start() }
        verify(exactly = 1) { mirror.schedule() }
        verify(exactly = 1) { widgetsInApp.start() }
    }

    @Test
    fun `the lifecycle observers are handed over, not added here`() {
        // This runs off the main thread, where a lifecycle refuses a new observer.
        val handedOver = mutableListOf<LifecycleObserver>()

        subject().start { handedOver += it }

        assertEquals(listOf<LifecycleObserver>(reminders, mirror, widgetsInApp), handedOver)
    }

    @Test
    fun `the Application injects no more than it needs before the first screen`() {
        // Each plain injected field is built inside super.onCreate(), on the main thread.
        val source = File("src/main/kotlin/tech/mmarca/openvitals/OpenVitalsApp.kt").readText()
        val eagerFields = Regex("""@Inject lateinit var \w+: (?!dagger\.Lazy<)""").findAll(source).count()

        assertWithMessage("eager @Inject fields in OpenVitalsApp. Put a new start-up actor in AppStartupActors.")
            .that(eagerFields)
            .isAtMost(2)
    }
}
