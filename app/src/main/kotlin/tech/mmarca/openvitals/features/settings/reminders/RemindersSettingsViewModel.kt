package tech.mmarca.openvitals.features.settings.reminders

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.healthcalculations.model.CycleReminderConfig
import tech.mmarca.healthcalculations.model.CycleReminderVisibility
import tech.mmarca.openvitals.core.reminders.hasNotificationPermission
import tech.mmarca.openvitals.data.repository.contract.CyclePreferences
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.data.repository.contract.VisitReminderRepository
import tech.mmarca.openvitals.domain.model.HydrationReminderConfig
import tech.mmarca.openvitals.domain.model.MindfulnessReminderConfig
import tech.mmarca.openvitals.domain.model.PillPlan
import tech.mmarca.openvitals.features.cycle.reminders.CycleReminderSettings
import tech.mmarca.openvitals.features.hydration.reminders.HydrationReminderSettings
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderSettings
import tech.mmarca.openvitals.features.mindfulness.reminders.MindfulnessReminderSettings

/**
 * The medication reminders, shown once there is a medication to remind of. [late] counts the last
 * week's late or lost ones. [medications] are those with doses to remind of, each with its own switch.
 */
@Immutable
data class MedicationRemindersState(
    val enabled: Boolean,
    val followUp: Boolean,
    val late: Int = 0,
    val medications: List<MedicationReminderRow> = emptyList(),
)

/** One medication's reminders, on or off on this phone. */
@Immutable
data class MedicationReminderRow(val id: String, val name: String, val on: Boolean)

/** A planned visit with a reminder still to come: the day it comes, and how often the visit repeats. */
@Immutable
data class VisitReminderRow(val visitId: String, val remindOn: LocalDate, val repeatMonths: Int?)

@Immutable
data class RemindersSettingsUiState(
    val canNotify: Boolean = true,
    val medications: MedicationRemindersState? = null,
    val hydration: HydrationReminderConfig = HydrationReminderConfig(),
    val mindfulness: MindfulnessReminderConfig = MindfulnessReminderConfig(),
    val cycle: CycleReminderConfig = CycleReminderConfig(),
    val pill: PillPlan = PillPlan(),
    val visits: List<VisitReminderRow> = emptyList(),
)

/** What the cycle reminders card changes. */
interface CycleReminderEditor {
    fun setCycleRemindersEnabled(enabled: Boolean)
    fun setDailyCheckIn(enabled: Boolean)
    fun setDailyCheckInTime(time: LocalTime)
    fun setPeriodWindow(enabled: Boolean)
    fun setPeriodWindowLeadDays(days: Int)
    fun setLateCycle(enabled: Boolean)
    fun setLateCycleGraceDays(days: Int)
    fun setVisibility(visibility: CycleReminderVisibility)
    fun setCustomTitle(title: String)
    fun setCustomBody(body: String)
}

/**
 * Every reminder the app has, on one screen: each kind's switch and what it is set to, through
 * the same settings the reminders read. A switch is turned on only once notifications may be
 * posted; the screen asks for that first. Visit reminders are set on each visit and only listed.
 */
@HiltViewModel
class RemindersSettingsViewModel(
    private val medications: MedicationReminderSettings,
    private val medicationRepository: MedicationRepository,
    private val hydration: HydrationReminderSettings,
    private val mindfulness: MindfulnessReminderSettings,
    private val cycle: CycleReminderSettings,
    private val cyclePreferences: CyclePreferences,
    private val visits: VisitReminderRepository,
    private val canNotify: () -> Boolean,
    private val clock: () -> ZonedDateTime = ZonedDateTime::now,
) : ViewModel(), CycleReminderEditor {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        medications: MedicationReminderSettings,
        medicationRepository: MedicationRepository,
        hydration: HydrationReminderSettings,
        mindfulness: MindfulnessReminderSettings,
        cycle: CycleReminderSettings,
        cyclePreferences: CyclePreferences,
        visits: VisitReminderRepository,
    ) : this(medications, medicationRepository, hydration, mindfulness, cycle, cyclePreferences, visits, { hasNotificationPermission(context) })

    private val _uiState = MutableStateFlow(RemindersSettingsUiState())
    val uiState: StateFlow<RemindersSettingsUiState> = _uiState.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { medicationRepository.changes().collect { loadMedications() } }
        viewModelScope.launch { visits.changes().collect { loadVisits() } }
    }

    /** Reads everything again: back on screen, the permission or a reminder may have changed elsewhere. */
    fun refresh() {
        _uiState.update {
            it.copy(
                canNotify = canNotify(),
                hydration = hydration.config().normalized(),
                mindfulness = mindfulness.config().normalized(),
                cycle = cycle.config(),
                pill = cyclePreferences.pillPlan(),
            )
        }
        viewModelScope.launch { loadMedications() }
        viewModelScope.launch { loadVisits() }
    }

    fun onPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(canNotify = granted || canNotify()) }
    }

    fun setMedicationRemindersEnabled(enabled: Boolean) {
        medications.setEnabled(enabled)
        _uiState.update { state -> state.copy(medications = state.medications?.copy(enabled = enabled, late = if (enabled) state.medications.late else 0)) }
    }

    fun setMedicationReminders(medicationId: String, on: Boolean) {
        medications.setMedicationReminders(medicationId, on)
        _uiState.update { state ->
            state.copy(
                medications = state.medications?.copy(
                    medications = state.medications.medications.map { if (it.id == medicationId) it.copy(on = on) else it },
                ),
            )
        }
    }

    fun setMedicationFollowUp(enabled: Boolean) {
        medications.setFollowUp(enabled)
        _uiState.update { state -> state.copy(medications = state.medications?.copy(followUp = enabled)) }
    }

    fun setHydrationRemindersEnabled(enabled: Boolean) = updateHydration { copy(enabled = enabled) }

    fun increaseHydrationInterval() = updateHydration { copy(intervalMinutes = intervalMinutes + HydrationReminderConfig.IntervalStepMinutes) }

    fun decreaseHydrationInterval() = updateHydration { copy(intervalMinutes = intervalMinutes - HydrationReminderConfig.IntervalStepMinutes) }

    fun setHydrationStart(time: LocalTime) = updateHydration { copy(activeStartTime = time.withSecond(0).withNano(0)) }

    fun setHydrationEnd(time: LocalTime) = updateHydration { copy(activeEndTime = time.withSecond(0).withNano(0)) }

    fun setMindfulnessRemindersEnabled(enabled: Boolean) = updateMindfulness { copy(enabled = enabled) }

    fun setMindfulnessTime(time: LocalTime) = updateMindfulness { copy(reminderTime = time) }

    override fun setCycleRemindersEnabled(enabled: Boolean) = updateCycle { copy(enabled = enabled) }

    override fun setDailyCheckIn(enabled: Boolean) = updateCycle { copy(dailyCheckInEnabled = enabled) }

    override fun setDailyCheckInTime(time: LocalTime) = updateCycle { copy(dailyCheckInTime = time) }

    override fun setPeriodWindow(enabled: Boolean) = updateCycle { copy(periodWindowEnabled = enabled) }

    override fun setPeriodWindowLeadDays(days: Int) = updateCycle { copy(periodWindowLeadDays = days) }

    override fun setLateCycle(enabled: Boolean) = updateCycle { copy(lateCycleEnabled = enabled) }

    override fun setLateCycleGraceDays(days: Int) = updateCycle { copy(lateCycleGraceDays = days) }

    override fun setVisibility(visibility: CycleReminderVisibility) = updateCycle { copy(visibility = visibility) }

    override fun setCustomTitle(title: String) = updateCycle { copy(customTitle = title) }

    override fun setCustomBody(body: String) = updateCycle { copy(customBody = body) }

    fun setPillReminder(enabled: Boolean) = updatePill { copy(reminderEnabled = enabled) }

    fun setPillReminderTime(time: LocalTime) = updatePill { copy(reminderTime = time) }

    private inline fun updateHydration(transform: HydrationReminderConfig.() -> HydrationReminderConfig) {
        val config = _uiState.value.hydration.transform().normalized()
        hydration.updateConfig(config)
        _uiState.update { it.copy(hydration = config) }
    }

    private inline fun updateMindfulness(transform: MindfulnessReminderConfig.() -> MindfulnessReminderConfig) {
        val config = _uiState.value.mindfulness.transform().normalized()
        mindfulness.updateConfig(config)
        _uiState.update { it.copy(mindfulness = config) }
    }

    private inline fun updateCycle(transform: CycleReminderConfig.() -> CycleReminderConfig) {
        val config = _uiState.value.cycle.transform().normalized()
        cycle.updateConfig(config)
        _uiState.update { it.copy(cycle = config) }
    }

    /** The pill reminder belongs to the pill scheme, which Settings → Cycle edits. Every edit is stamped, so the newer one wins a sync. */
    private inline fun updatePill(transform: PillPlan.() -> PillPlan) {
        val plan = cyclePreferences.pillPlan().transform().copy(updatedAt = Instant.now()).normalized()
        cyclePreferences.setPillPlan(plan)
        cycle.applyStoredConfig()
        _uiState.update { it.copy(pill = plan) }
    }

    private suspend fun loadMedications() {
        val state = runCatching {
            val plans = medicationRepository.plans().filterNot { it.medication.isDeleted }
            if (plans.isEmpty()) return@runCatching null
            val enabled = medications.enabled()
            val muted = medications.mutedMedications()
            // Only a medication with doses due has reminders: not one taken as needed, nor an archived one.
            val rows = plans.filter { it.current != null && !it.isAsNeeded && !it.medication.isArchived }
                .sortedBy { it.medication.displayName.lowercase() }
                .map { MedicationReminderRow(it.medication.id, it.medication.displayName, it.medication.id !in muted) }
            MedicationRemindersState(
                enabled = enabled,
                followUp = medications.followUp(),
                late = if (enabled) medications.lateOrMissedLastWeek() else 0,
                medications = rows,
            )
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        _uiState.update { it.copy(medications = state) }
    }

    private suspend fun loadVisits() {
        val today = clock().toLocalDate()
        val rows = runCatching {
            visits.all()
                .mapNotNull { reminder ->
                    val day = reminder.remindOn?.takeIf { reminder.hasReminder && reminder.notifiedAt == null && !it.isBefore(today) }
                    day?.let { VisitReminderRow(reminder.visitId, it, reminder.repeatMonths) }
                }
                .sortedBy { it.remindOn }
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
        _uiState.update { it.copy(visits = rows) }
    }
}
