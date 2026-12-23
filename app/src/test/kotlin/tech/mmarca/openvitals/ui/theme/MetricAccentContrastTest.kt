package tech.mmarca.openvitals.ui.theme

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * Every colour that draws data clears WCAG 1.4.11's 3:1 on the page and on a card, light and dark.
 * This measures rather than pins hex values, because brightening is the regression. A card is
 * lighter than the page in dark and darker in light, so it is the harder of the two.
 */
class MetricAccentContrastTest {

    @Test
    fun `every data colour clears 3 to 1 on the page and on a card`() {
        val failures = DataColors.flatMap { (name, color) ->
            Surfaces.mapNotNull { (surfaceName, surface) ->
                val ratio = contrastRatio(color, surface)
                "%s: %.2f:1 on the %s".format(name, ratio, surfaceName).takeIf { ratio < GraphicalObjectFloor }
            }
        }

        assertWithMessage("drawn as chart strokes, dots and icons: re-measure before brightening one")
            .that(failures)
            .isEmpty()
    }

    @Test
    fun `an accent used as small text reads on the page and on a card`() {
        val failures = Schemes.flatMap { (schemeName, scheme) ->
            DataColors.mapNotNull { (name, color) ->
                val text = readableAccent(color, scheme.onSurface, scheme.surfaces)
                val worst = scheme.surfaces.minOf { contrastRatio(text, it) }
                "%s: %.2f:1 in %s".format(name, worst, schemeName).takeIf { worst < TextContrastFloor }
            }
        }

        assertWithMessage("accentTextColor must clear WCAG 1.4.3's 4.5:1").that(failures).isEmpty()
    }

    @Test
    fun `a colour that already reads is left alone`() {
        assertWithMessage("no shift needed")
            .that(readableAccent(Color.Black, Color(0xFF1A1C1E), listOf(LightSurface, LightCard)))
            .isEqualTo(Color.Black)
    }

    @Test
    fun `button labels read on the outdoor recording accents`() {
        listOf(RecordingOutdoorLightColorScheme, RecordingOutdoorDarkColorScheme).forEach { scheme ->
            assertWithMessage("onPrimary on primary")
                .that(contrastRatio(scheme.onPrimary, scheme.primary))
                .isAtLeast(TextContrastFloor)
        }
    }

    @Test
    fun `the contrast maths agrees with a known pair`() {
        // Guards the guard: black on white is exactly 21:1 by definition.
        assertWithMessage("black on white must be 21:1")
            .that(contrastRatio(Color.Black, Color.White))
            .isWithin(0.01)
            .of(21.0)
        assertWithMessage("a colour against itself is 1:1")
            .that(contrastRatio(LightSurface, LightSurface))
            .isWithin(0.001)
            .of(1.0)
    }

    private class Scheme(val onSurface: Color, val surfaces: List<Color>)

    private companion object {
        /** WCAG 1.4.11: graphical objects and user-interface components. */
        const val GraphicalObjectFloor = 3.0

        /** `surface` and `surfaceContainer` of the light scheme, then of the dark one. */
        val LightSurface = Color(0xFFFCFCFF)
        val LightCard = Color(0xFFEFF1F4)
        val DarkSurface = SurfaceDark
        val DarkCard = SurfaceContainerDark

        val Surfaces = listOf(
            "light page" to LightSurface,
            "light card" to LightCard,
            "dark page" to DarkSurface,
            "dark card" to DarkCard,
        )

        val Schemes = listOf(
            "light" to Scheme(Color(0xFF1A1C1E), listOf(LightSurface, LightCard)),
            "dark" to Scheme(Color(0xFFE0E3E6), listOf(DarkSurface, DarkCard)),
        )

        val DataColors: List<Pair<String, Color>> = listOf(
            "steps" to StepsColor,
            "distance" to DistanceColor,
            "sleep" to SleepColor,
            "heart" to HeartColor,
            "vitals" to VitalsColor,
            "weight" to WeightColor,
            "calories" to CaloriesColor,
            "hydration" to HydrationColor,
            "nutrition" to NutritionColor,
            "workout" to WorkoutColor,
            "body fat" to BodyFatColor,
            "floors" to FloorsColor,
            "active calories" to ActiveCaloriesColor,
            "elevation" to ElevationColor,
            "wheelchair pushes" to WheelchairPushesColor,
            "mindfulness" to MindfulnessColor,
            "cycle" to CycleColor,
            "oxygen" to OxygenColor,
            "respiratory" to RespiratoryColor,
            "temperature" to TemperatureColor,
            "VO2 max" to Vo2MaxColor,
            "glucose" to GlucoseColor,
            "carbohydrates" to CarbohydratesColor,
            "fat" to FatColor,
            "vitamins" to VitaminsColor,
            "minerals" to MineralsColor,
            "sleep awake" to SleepAwakeColor,
            "sleep light" to SleepLightColor,
            "sleep deep" to SleepDeepColor,
            "sleep REM" to SleepRemColor,
            "sleep awake in bed" to SleepAwakeInBedColor,
            "sleep unstaged" to SleepUnstagedColor,
            "sleep out of bed" to SleepOutOfBedColor,
            "sleep unknown stage" to SleepUnknownStageColor,
        )
    }
}
