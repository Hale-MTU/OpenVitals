package tech.mmarca.openvitals.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/**
 * [accent] for text below 24px. An accent clears the 3:1 a stroke or an icon needs, not the 4.5:1
 * small text does, so this mixes in the text colour until it reads on the page and on a card. A
 * colour that already reads comes back as it is.
 */
@Composable
fun accentTextColor(accent: Color): Color {
    val scheme = MaterialTheme.colorScheme
    val onSurface = scheme.onSurface
    val surface = scheme.surface
    val card = scheme.surfaceContainer
    return remember(accent, onSurface, surface, card) {
        readableAccent(accent, onSurface, listOf(surface, card))
    }
}

internal fun readableAccent(accent: Color, onSurface: Color, surfaces: List<Color>): Color =
    (0..MixSteps).asSequence()
        .map { step -> lerp(accent, onSurface, step / MixSteps.toFloat()) }
        .firstOrNull { mixed -> surfaces.all { contrastRatio(mixed, it) >= TextContrastFloor } }
        ?: onSurface

/** WCAG 2.x contrast of two opaque colours, 1 to 21. */
internal fun contrastRatio(a: Color, b: Color): Double {
    val lighter = maxOf(a.luminance(), b.luminance())
    val darker = minOf(a.luminance(), b.luminance())
    return (lighter + 0.05) / (darker + 0.05)
}

/** WCAG 1.4.3 for text that is not large. */
internal const val TextContrastFloor = 4.5
private const val MixSteps = 20
