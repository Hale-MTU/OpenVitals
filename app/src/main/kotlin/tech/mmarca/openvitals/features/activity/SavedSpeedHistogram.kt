package tech.mmarca.openvitals.features.activity

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
internal fun SavedSpeedHistogram(bins: List<SavedSpeedBin>, units: UnitFormatter) {
    val maximum = bins.maxOf { it.millis }.coerceAtLeast(1L)
    val color = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(stringResource(R.string.saved_route_histogram_body), style = MaterialTheme.typography.bodySmall)
        bins.forEach { bin ->
            val range = "${units.speed(bin.lower).value}–${units.speed(bin.upper).text}"
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(range, style = MaterialTheme.typography.bodyMedium)
                Text(savedElapsed(bin.millis.toDouble()), style = MaterialTheme.typography.bodyMedium)
            }
            Canvas(Modifier.fillMaxWidth().height(SpeedHistogramBarHeight)) {
                drawRect(color, size = Size(size.width * (bin.millis.toDouble() / maximum).toFloat(), size.height))
            }
        }
    }
}

private val SpeedHistogramBarHeight = 5.dp
