package tech.mmarca.openvitals.ui.theme

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** A role left out of a scheme falls back to Material's purple-grey, and nothing says so. */
class InverseRolesTest {

    @Test
    fun `every static scheme inverts its own text and page`() {
        Schemes.forEach { (name, scheme) ->
            assertWithMessage("$name inverseSurface").that(scheme.inverseSurface).isEqualTo(scheme.onSurface)
            assertWithMessage("$name text on a snackbar")
                .that(contrastRatio(scheme.inverseOnSurface, scheme.inverseSurface))
                .isAtLeast(TextContrastFloor)
            assertWithMessage("$name action on a snackbar")
                .that(contrastRatio(scheme.inversePrimary, scheme.inverseSurface))
                .isAtLeast(TextContrastFloor)
        }
    }

    private companion object {
        val Schemes = listOf(
            "light" to LightColorScheme,
            "dark" to DarkColorScheme,
            "outdoor light" to RecordingOutdoorLightColorScheme,
            "outdoor dark" to RecordingOutdoorDarkColorScheme,
        )
    }
}
