package tech.mmarca.openvitals.features.settings.reminders

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.reminders.ReminderKind
import tech.mmarca.openvitals.features.hydration.HydrationReminderCard
import tech.mmarca.openvitals.features.mindfulness.MindfulnessReminderCard
import tech.mmarca.openvitals.features.settings.SettingsSection
import tech.mmarca.openvitals.features.settings.SettingsSectionList
import tech.mmarca.openvitals.ui.components.NotificationPermissionRequest
import tech.mmarca.openvitals.ui.components.SectionHeader
import tech.mmarca.openvitals.ui.components.rememberNotificationPermissionRequest
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * Settings → Reminders: every reminder the app has, with its switch and what it is set to. A
 * screen that links here names the [focus] it came for, which is scrolled to once.
 */
@Composable
fun RemindersSettingsScreen(
    viewModel: RemindersSettingsViewModel,
    focus: ReminderKind? = null,
    dateTimeFormatterProvider: DateTimeFormatterProvider = DateTimeFormatterProvider(),
    onOpenVisit: (String) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val permission = rememberNotificationPermissionRequest(onResult = viewModel::onPermissionResult)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    val keys = remindersKeys(state)
    val listState = rememberLazyListState()
    var scrolled by rememberSaveable { mutableStateOf(focus == null) }
    val target = focus?.let { keys.indexOf(it.name) } ?: -1
    LaunchedEffect(target) {
        if (!scrolled && target >= 0) {
            listState.animateScrollToItem(target)
            scrolled = true
        }
    }

    SettingsSectionList(state = listState) {
        remindersItems(state, viewModel, permission, dateTimeFormatterProvider, onOpenVisit)
    }
}

/** The keys of the items [remindersItems] lays out, in their order, so a kind can be scrolled to. */
private fun remindersKeys(state: RemindersSettingsUiState): List<String> = buildList {
    add(HeaderKey)
    add(AboutKey)
    if (state.medications != null) add(ReminderKind.MEDICATIONS.name)
    add(ReminderKind.HYDRATION.name)
    add(ReminderKind.MINDFULNESS.name)
    add(ReminderKind.CYCLE.name)
    add(ReminderKind.VISITS.name)
}

private fun LazyListScope.remindersItems(
    state: RemindersSettingsUiState,
    viewModel: RemindersSettingsViewModel,
    permission: NotificationPermissionRequest,
    formatters: DateTimeFormatterProvider,
    onOpenVisit: (String) -> Unit,
) {
    // Each card keeps the gap above it, so the one scrolled to is not flush with the top.
    val card = Modifier.padding(start = LayoutMetrics.screenGutter, end = LayoutMetrics.screenGutter, top = Spacing.sm)
    item(key = HeaderKey) { SectionHeader(stringResource(SettingsSection.REMINDERS.titleRes)) }
    item(key = AboutKey) {
        RemindersAboutCard(canNotify = state.canNotify, onGrant = { permission.request {} }, modifier = card)
    }
    state.medications?.let { medications ->
        item(key = ReminderKind.MEDICATIONS.name) {
            MedicationRemindersSettingsCard(
                state = medications,
                onTurnOn = { permission.request { viewModel.setMedicationRemindersEnabled(true) } },
                onTurnOff = { viewModel.setMedicationRemindersEnabled(false) },
                onFollowUpChange = viewModel::setMedicationFollowUp,
                onMedicationChange = viewModel::setMedicationReminders,
                modifier = card,
            )
        }
    }
    item(key = ReminderKind.HYDRATION.name) {
        HydrationReminderCard(
            config = state.hydration,
            hasNotificationPermission = state.canNotify,
            dateTimeFormatterProvider = formatters,
            onToggleReminders = viewModel::setHydrationRemindersEnabled,
            onRequestNotificationPermission = { permission.request { viewModel.setHydrationRemindersEnabled(true) } },
            onDecreaseInterval = viewModel::decreaseHydrationInterval,
            onIncreaseInterval = viewModel::increaseHydrationInterval,
            onSelectActiveStartTime = viewModel::setHydrationStart,
            onSelectActiveEndTime = viewModel::setHydrationEnd,
            modifier = card,
        )
    }
    item(key = ReminderKind.MINDFULNESS.name) {
        MindfulnessReminderCard(
            config = state.mindfulness,
            hasNotificationPermission = state.canNotify,
            dateTimeFormatterProvider = formatters,
            onToggleReminders = viewModel::setMindfulnessRemindersEnabled,
            onRequestNotificationPermission = { permission.request { viewModel.setMindfulnessRemindersEnabled(true) } },
            onSelectReminderTime = viewModel::setMindfulnessTime,
            modifier = card,
        )
    }
    item(key = ReminderKind.CYCLE.name) {
        CycleRemindersCard(
            config = state.cycle,
            pill = state.pill,
            hasNotificationPermission = state.canNotify,
            dateTimeFormatterProvider = formatters,
            editor = viewModel,
            onTurnOn = { permission.request { viewModel.setCycleRemindersEnabled(true) } },
            onRequestNotificationPermission = { permission.request {} },
            onSetPillReminder = viewModel::setPillReminder,
            onSetPillReminderTime = viewModel::setPillReminderTime,
            modifier = card,
        )
    }
    item(key = ReminderKind.VISITS.name) {
        VisitRemindersCard(rows = state.visits, formatters = formatters, onOpenVisit = onOpenVisit, modifier = card)
    }
}

private const val HeaderKey = "header"
private const val AboutKey = "about"
