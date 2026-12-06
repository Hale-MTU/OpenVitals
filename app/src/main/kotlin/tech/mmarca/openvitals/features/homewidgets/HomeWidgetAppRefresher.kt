package tech.mmarca.openvitals.features.homewidgets

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync

/**
 * Keeps the placed widgets level with the app while it is in use, so a tile never shows one
 * number and the screen behind it another. The widgets are redrawn when the app comes to the
 * front, which is also what a tap on a widget does, and each time the local copy of Health
 * Connect takes something new. The interval the user chose is for when the app is closed.
 *
 * It runs in the process and not through `WorkManager`: the app is in front, and a unique work
 * with KEEP drops an ask that arrives while a run is reading what is about to be stale.
 */
@Singleton
class HomeWidgetAppRefresher internal constructor(
    private val changes: Flow<Unit>,
    private val scope: CoroutineScope,
    private val settleMillis: Long,
    private val refresh: suspend () -> Unit,
) : DefaultLifecycleObserver {

    @Inject
    constructor(@ApplicationContext context: Context, mirrorSync: MirrorSync) : this(
        changes = mirrorSync.dataChanged,
        scope = HomeWidgetScope,
        settleMillis = SettleMillis,
        refresh = {
            val appContext = context.applicationContext
            if (anyHomeWidgetPlaced(appContext)) refreshPlacedHomeWidgetsInProcess(appContext)
        },
    )

    private val asks = Channel<Unit>(Channel.CONFLATED)

    /** Starts listening. Called once, at app start. */
    fun start() {
        scope.launch {
            for (ask in asks) {
                // A pull lands in passes: let them settle, and take the asks they made as this one.
                delay(settleMillis)
                asks.tryReceive()
                runCatching { refresh() }
            }
        }
        scope.launch { changes.collect { request() } }
    }

    /** One redraw soon. Asks made before it starts are that one; an ask made while it runs is one more. */
    fun request() {
        asks.trySend(Unit)
    }

    override fun onStart(owner: LifecycleOwner) = request()

    private companion object {
        const val SettleMillis = 1_500L
    }
}
