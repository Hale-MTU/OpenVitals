package tech.mmarca.openvitals.architecture

import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * Filled means selected or active, so chrome is outlined. `Icons.Outlined` keeps that promise for all
 * but a few names: these are drawn solid there too, and each has an outlined twin.
 */
class SolidGlyphTest {

    @Test
    fun `no glyph that is solid under an outlined name`() {
        val found = File(SourceRoot).walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    "${file.relativeTo(File(SourceRoot))}:${index + 1}".takeIf { Solid.containsMatchIn(line) }
                }
            }
            .toList()

        assertWithMessage("use FavoriteBorder and StarOutline").that(found).isEmpty()
    }

    private companion object {
        const val SourceRoot = "src/main/kotlin/tech/mmarca/openvitals"
        val Solid = Regex("""\bIcons\.Outlined\.(Favorite|Star)\b""")
    }
}
