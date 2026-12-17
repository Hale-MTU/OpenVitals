package tech.mmarca.openvitals.features.homewidgets

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.PreviewSizeMode
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.dayDoses
import tech.mmarca.openvitals.navigation.Screen

/**
 * Today's doses on the home screen: how they stand at each time of the day, and the next one.
 * It names no medication. A home screen is seen by whoever is near the phone, and a list of
 * times says enough to the person who takes them. A tap opens the medications screen, where
 * a dose is logged.
 */
class HomeMedicationsWidget : GlanceAppWidget() {
    override val stateDefinition = HomeMedicationsWidgetState.definition
    override val sizeMode = SizeMode.Responsive(HomeMedicationsWidgetSizes)
    override val previewSizeMode: PreviewSizeMode get() = sizeMode

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { HomeMedicationsWidgetContentFromState() }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) = provideMedicationsPreview()
}

/** The medications are the app's own, in Room: the refresh skips WorkManager and its queue delay. */
class HomeMedicationsWidgetReceiver : UpdatingHomeWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HomeMedicationsWidget()

    override fun requestRefresh(context: Context, appWidgetIds: IntArray) {
        HomeWidgetScope.launch { refreshMedicationsWidgets(context, appWidgetIds) }
    }
}

object HomeMedicationsWidgetState {
    val dateKey = stringPreferencesKey("medications_date")
    val inUseKey = booleanPreferencesKey("medications_in_use")
    val groupsKey = stringPreferencesKey("medications_groups")
    val besideKey = intPreferencesKey("medications_taken_beside")
    val definition = androidx.glance.state.PreferencesGlanceStateDefinition
}

/** The doses due at one time of today: how many nothing was said of, how many were taken, how many skipped. */
internal data class HomeMedicationGroup(val time: LocalTime, val open: Int, val taken: Int, val skipped: Int)

/**
 * What the widget stores: counts by time of day for [date], and the doses taken beside the
 * schedule. Counts and times, not text and not standings: whether a dose is still ahead or
 * already late is worked out when the widget draws, since the clock moves and the snapshot does not.
 */
internal data class HomeMedicationsSnapshot(
    val date: LocalDate?,
    val inUse: Boolean = false,
    val groups: List<HomeMedicationGroup> = emptyList(),
    val takenBeside: Int = 0,
) {
    companion object {
        fun from(plans: List<MedicationPlan>, logs: List<DoseLog>, now: LocalDateTime): HomeMedicationsSnapshot {
            val today = now.toLocalDate()
            val inUse = plans.filterNot { it.medication.isDeleted || it.medication.isArchived }
            val doses = dayDoses(inUse, logs, today, today, now)[today].orEmpty()
            // A dose due before its medication was added is no reminder's business, nor the widget's, until it is logged.
            val (scheduled, beside) = doses.filter { it.standing != DoseStanding.EARLY }.partition { it.scheduled && it.slot != null }
            val groups = scheduled.groupBy { it.slot!!.time }.toSortedMap().map { (time, group) ->
                HomeMedicationGroup(
                    time = time,
                    open = group.count { it.standing == DoseStanding.NOT_LOGGED || it.standing == DoseStanding.UPCOMING },
                    taken = group.count { it.standing == DoseStanding.TAKEN },
                    skipped = group.count { it.standing == DoseStanding.SKIPPED },
                )
            }
            return HomeMedicationsSnapshot(today, inUse.isNotEmpty(), groups, beside.count { it.standing == DoseStanding.TAKEN })
        }
    }
}

internal fun MutablePreferences.putMedicationsSnapshot(snapshot: HomeMedicationsSnapshot) {
    if (snapshot.date == null) remove(HomeMedicationsWidgetState.dateKey) else this[HomeMedicationsWidgetState.dateKey] = snapshot.date.toString()
    this[HomeMedicationsWidgetState.inUseKey] = snapshot.inUse
    this[HomeMedicationsWidgetState.groupsKey] = snapshot.groups.joinToString(";") { "${it.time},${it.open},${it.taken},${it.skipped}" }
    this[HomeMedicationsWidgetState.besideKey] = snapshot.takenBeside
}

/** A stored group that does not read is left out; a widget that was never refreshed reads as no date. */
internal fun Preferences.toMedicationsSnapshot(): HomeMedicationsSnapshot = HomeMedicationsSnapshot(
    date = this[HomeMedicationsWidgetState.dateKey]?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    inUse = this[HomeMedicationsWidgetState.inUseKey] ?: false,
    groups = this[HomeMedicationsWidgetState.groupsKey].orEmpty().split(';').mapNotNull { text ->
        val parts = text.split(',')
        runCatching { HomeMedicationGroup(LocalTime.parse(parts[0]), parts[1].toInt(), parts[2].toInt(), parts[3].toInt()) }.getOrNull()
    },
    takenBeside = this[HomeMedicationsWidgetState.besideKey] ?: 0,
)

/** How a time of the day stands at the moment the widget draws. */
internal enum class HomeMedicationStanding { NOT_LOGGED, UPCOMING, TAKEN, SKIPPED }

/**
 * What the widget shows at [now]: one figure with what it is, and a line for each time of the
 * day. The figure is the doses not logged while there are any, else the time of the next dose
 * today, else how many were taken today. A snapshot of another day shows nothing of it: the
 * widget waits for the refresh that follows midnight.
 */
internal data class HomeMedicationsView(
    val notLogged: Int,
    val nextDose: LocalTime?,
    val taken: Int,
    val lines: List<Pair<LocalTime, HomeMedicationStanding>>,
) {
    companion object {
        fun of(snapshot: HomeMedicationsSnapshot, now: LocalDateTime): HomeMedicationsView? {
            if (!snapshot.inUse || snapshot.date != now.toLocalDate()) return null
            val time = now.toLocalTime()
            val lines = snapshot.groups.map { group ->
                group.time to when {
                    group.open > 0 && group.time.isAfter(time) -> HomeMedicationStanding.UPCOMING
                    group.open > 0 -> HomeMedicationStanding.NOT_LOGGED
                    group.taken > 0 -> HomeMedicationStanding.TAKEN
                    else -> HomeMedicationStanding.SKIPPED
                }
            }
            return HomeMedicationsView(
                notLogged = snapshot.groups.filter { !it.time.isAfter(time) }.sumOf { it.open },
                nextDose = lines.firstOrNull { it.second == HomeMedicationStanding.UPCOMING }?.first,
                taken = snapshot.groups.sumOf { it.taken } + snapshot.takenBeside,
                lines = lines,
            )
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface HomeMedicationsWidgetEntryPoint {
    fun medicationRepository(): MedicationRepository
}

/** Re-reads today's doses into the widget state. A read that throws aborts before the write, so the last snapshot stays. */
suspend fun refreshHomeMedicationsWidget(context: Context, appWidgetId: Int) {
    val appContext = context.applicationContext
    if (!hasAppWidgetInfo(appContext, appWidgetId)) return
    val glanceId = glanceAppWidgetId(appWidgetId)
    val repository = EntryPointAccessors.fromApplication(appContext, HomeMedicationsWidgetEntryPoint::class.java).medicationRepository()
    val now = LocalDateTime.now()
    val snapshot = HomeMedicationsSnapshot.from(repository.plans(), repository.doses(now.toLocalDate(), now.toLocalDate()), now)
    updateAppWidgetState(appContext, HomeMedicationsWidgetState.definition, glanceId) { preferences ->
        preferences.toMutablePreferences().apply { putMedicationsSnapshot(snapshot) }
    }
    HomeMedicationsWidget().update(appContext, glanceId)
}

private suspend fun refreshMedicationsWidgets(context: Context, appWidgetIds: IntArray) {
    for (appWidgetId in appWidgetIds) {
        try {
            refreshHomeMedicationsWidget(context, appWidgetId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            Log.e(HomeWidgetLogTag, "Medications widget $appWidgetId refresh failed", throwable)
        }
    }
}

/**
 * Redraws the placed medications widgets when a medication or a dose changes, whoever changed
 * it: a screen, a reminder's button, a sync. With no widget placed it reads nothing.
 */
@Singleton
class HomeMedicationsWidgetUpdater @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: MedicationRepository,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        HomeWidgetScope.launch {
            // One save announces itself several times; the last announcement is the one to draw.
            repository.changes().conflate().collect {
                val placed = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, HomeMedicationsWidgetReceiver::class.java))
                if (placed.isNotEmpty()) refreshMedicationsWidgets(context, placed)
            }
        }
    }
}

/** Where a tap on the widget goes. */
internal fun homeMedicationsWidgetRoute(): String = Screen.Medications.route

@Composable
private fun HomeMedicationsWidgetContentFromState() {
    HomeMedicationsWidgetContent(snapshot = currentState<Preferences>().toMedicationsSnapshot(), now = LocalDateTime.now())
}

@Composable
internal fun HomeMedicationsWidgetContent(snapshot: HomeMedicationsSnapshot, now: LocalDateTime) {
    val context = LocalContext.current
    val view = HomeMedicationsView.of(snapshot, now)
    val expanded = LocalSize.current.height >= HomeMedicationsWidgetSizes.maxOf { it.height }
    val times = DateTimeFormatterProvider().shortTime()
    val muted = TextStyle(color = ColorProvider(WidgetMutedText), fontSize = LabelSize)
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(WidgetBackground))
            .clickable(actionStartActivity(openMetricIntent(context, homeMedicationsWidgetRoute())))
            .padding(MedicationsPadding),
    ) {
        Text(text = context.getString(R.string.medications_title), style = muted)
        Spacer(GlanceModifier.height(MedicationsGap))
        if (view == null) {
            // No medication in use says so. A snapshot of another day says nothing: the refresh after midnight is on its way.
            if (snapshot.date != null && !snapshot.inUse) {
                Text(
                    text = context.getString(R.string.medications_empty_title),
                    style = TextStyle(color = ColorProvider(WidgetPrimaryText), fontSize = TitleSize),
                )
            }
            return@Column
        }
        val (figure, label) = when {
            view.notLogged > 0 -> view.notLogged.toString() to R.string.medications_not_logged
            view.nextDose != null -> times.format(view.nextDose) to R.string.medications_next_dose
            else -> view.taken.toString() to R.string.medications_taken
        }
        Text(text = figure, style = TextStyle(color = ColorProvider(WidgetPrimaryText), fontSize = ValueSize, fontWeight = FontWeight.Bold))
        Text(text = context.getString(label), style = muted)
        if (expanded) {
            Spacer(GlanceModifier.height(MedicationsGap))
            view.lines.take(MaxLines).forEach { (time, standing) ->
                Text(
                    text = times.format(time) + " · " + context.getString(standing.labelRes),
                    style = TextStyle(
                        color = ColorProvider(if (standing == HomeMedicationStanding.NOT_LOGGED) WidgetPrimaryText else WidgetMutedText),
                        fontSize = LabelSize,
                        fontWeight = if (standing == HomeMedicationStanding.NOT_LOGGED) FontWeight.Medium else FontWeight.Normal,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

private val HomeMedicationStanding.labelRes: Int
    get() = when (this) {
        HomeMedicationStanding.NOT_LOGGED -> R.string.medications_not_logged
        HomeMedicationStanding.UPCOMING -> R.string.medications_upcoming
        HomeMedicationStanding.TAKEN -> R.string.medications_taken
        HomeMedicationStanding.SKIPPED -> R.string.medications_skipped
    }

private val HomeMedicationsWidgetSizes = setOf(
    DpSize(220.dp, 110.dp),
    DpSize(220.dp, 180.dp),
)
private val MedicationsPadding = 16.dp
private val MedicationsGap = 6.dp
private val LabelSize = 12.sp
private val TitleSize = 15.sp
private val ValueSize = 24.sp
private const val MaxLines = 5
