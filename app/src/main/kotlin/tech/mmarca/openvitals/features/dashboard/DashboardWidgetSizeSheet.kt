package tech.mmarca.openvitals.features.dashboard

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.ui.theme.Spacing

private val SizeOptionSelectedBorder = 2.dp
private val SizeOptionBorder = 1.dp

/**
 * Which tile the size sheet is open for, and the tile whose new size the
 * pager still has to follow.
 */
@Stable
internal class DashboardWidgetSizeSheetState(
    private val sizes: () -> Map<DashboardWidgetId, DashboardWidgetSize>,
    private val onResize: (DashboardWidgetId, DashboardWidgetSize) -> Unit,
) {
    var widgetId by mutableStateOf<DashboardWidgetId?>(null)
        private set

    private var pendingReveal by mutableStateOf<Pair<DashboardWidgetId, DashboardWidgetSize>?>(null)

    /**
     * The resized tile, once its size has reached the layout: only then do
     * the pages hold the place it moved to.
     */
    val revealWidgetId: DashboardWidgetId?
        get() = pendingReveal?.takeIf { (id, size) -> sizes().sizeOf(id) == size }?.first

    fun sizeOf(id: DashboardWidgetId): DashboardWidgetSize = sizes().sizeOf(id)

    fun open(id: DashboardWidgetId) {
        widgetId = id
    }

    fun dismiss() {
        widgetId = null
    }

    fun select(size: DashboardWidgetSize) {
        val id = widgetId ?: return
        widgetId = null
        if (sizeOf(id) == size) return
        pendingReveal = id to size
        onResize(id, size)
    }

    fun revealed() {
        pendingReveal = null
    }
}

@Composable
internal fun rememberDashboardWidgetSizeSheetState(
    sizes: Map<DashboardWidgetId, DashboardWidgetSize>,
    onResize: (DashboardWidgetId, DashboardWidgetSize) -> Unit,
): DashboardWidgetSizeSheetState {
    val currentSizes by rememberUpdatedState(sizes)
    val currentOnResize by rememberUpdatedState(onResize)
    return remember {
        DashboardWidgetSizeSheetState(
            sizes = { currentSizes },
            onResize = { id, size -> currentOnResize(id, size) },
        )
    }
}

/**
 * The sizes one tile can take, each drawn as the tile itself at that size:
 * the one-column sizes side by side, the two-column ones under them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardWidgetSizeSheet(
    state: DashboardWidgetSizeSheetState,
    specsById: Map<DashboardWidgetId, DashboardWidgetSpec>,
) {
    val widgetId = state.widgetId ?: return
    val spec = specsById[widgetId] ?: return
    val allowed = remember(widgetId) { widgetId.allowedSizes() }
    val selected = state.sizeOf(widgetId)

    ModalBottomSheet(
        onDismissRequest = state::dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = DashboardScreenPadding)
                .padding(bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                text = stringResource(R.string.dashboard_widget_size_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = spec.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val oneColumn = allowed.filter { it.columnSpan == 1 }
            if (oneColumn.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DashboardWidgetGridSpacing),
                    verticalAlignment = Alignment.Top,
                ) {
                    oneColumn.forEach { size ->
                        DashboardWidgetSizeOption(
                            spec = spec,
                            size = size,
                            selected = size == selected,
                            onSelect = { state.select(size) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // A lone one-column size keeps its true width.
                    if (oneColumn.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            allowed.filter { it.columnSpan > 1 }.forEach { size ->
                DashboardWidgetSizeOption(
                    spec = spec,
                    size = size,
                    selected = size == selected,
                    onSelect = { state.select(size) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun DashboardWidgetSizeOption(
    spec: DashboardWidgetSpec,
    size: DashboardWidgetSize,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowHeight = dashboardWidgetRowHeight()
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The row is the control; the button only shows the choice.
            RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(Spacing.sm))
            Text(
                text = dashboardWidgetSizeLabel(size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight * size.rowSpan + DashboardWidgetGridSpacing * (size.rowSpan - 1))
                .border(
                    width = if (selected) SizeOptionSelectedBorder else SizeOptionBorder,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                    shape = MaterialTheme.shapes.medium,
                )
                // A picture of the tile: the option's name is what a screen reader needs.
                .clearAndSetSemantics {},
        ) {
            spec.content(Modifier.fillMaxSize(), size)
        }
    }
}

@Composable
internal fun dashboardWidgetSizeLabel(size: DashboardWidgetSize): String =
    stringResource(
        when (size) {
            DashboardWidgetSize.SMALL -> R.string.dashboard_widget_size_small
            DashboardWidgetSize.TALL -> R.string.dashboard_widget_size_tall
            DashboardWidgetSize.WIDE -> R.string.dashboard_widget_size_wide
            DashboardWidgetSize.LARGE -> R.string.dashboard_widget_size_large
        },
    )
