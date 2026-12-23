package tech.mmarca.openvitals.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp

/** The step of Android's font size setting where two columns stop holding a value and its unit. */
internal const val LargeTextScale = 1.5f

/** Whether things that sit side by side should stack, because the user made the text this large. */
@Composable
@ReadOnlyComposable
fun isLargeText(): Boolean = LocalDensity.current.fontScale >= LargeTextScale

/**
 * The height one line of [style] really takes. Android scales large sizes less than small ones, and
 * Compose keeps the ratio of line height to font size, so `lineHeight.toDp()` comes out short.
 */
fun Density.lineHeightOf(style: TextStyle): Dp =
    style.fontSize.toDp() * (style.lineHeight.value / style.fontSize.value)
