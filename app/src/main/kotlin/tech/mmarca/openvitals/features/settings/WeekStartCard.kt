package tech.mmarca.openvitals.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import java.time.DayOfWeek
import java.time.format.TextStyle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.WeekStartOptions
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.SegmentedChoice
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/** The day a week starts on. It counts with rolling dates too, where month calendars still have a column per weekday. */
@Composable
internal fun WeekStartCard(
    selected: DayOfWeek,
    onSelect: (DayOfWeek) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(LayoutMetrics.cardPadding)) {
            Text(text = stringResource(R.string.settings_week_start_title), style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(R.string.settings_week_start_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.xs),
            )
            SegmentedChoice(
                options = WeekStartOptions,
                selected = selected,
                onSelect = onSelect,
                modifier = Modifier.padding(top = Spacing.md),
            ) { day ->
                // Many languages write a weekday in lower case; on its own as a label it takes a capital.
                day.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
            }
        }
    }
}
