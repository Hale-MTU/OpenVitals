package tech.mmarca.openvitals.architecture

import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test

/**
 * A switch, checkbox or radio button that handles its own tap has no name: TalkBack reads "switch,
 * off", and only the control reacts, not its label. The row takes the tap and the control gets null.
 * `SwitchRow`, `CheckRow` and `RadioRow` in `ui/components` do both.
 */
class NamedControlTest {

    @Test
    fun `no switch, checkbox or radio button handles its own tap`() {
        val bare = File(SourceRoot).walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                val text = file.readText()
                Control.findAll(text)
                    .filterNot { match -> NullHandler.containsMatchIn(arguments(text, match.range.last)) }
                    .map { match -> "${file.name}:${text.substring(0, match.range.first).count { it == '\n' } + 1}" }
            }
            .toList()

        assertWithMessage("controls that handle their own tap. Use SwitchRow, CheckRow or RadioRow: $bare")
            .that(bare)
            .isEmpty()
    }

    /** What is between the parenthesis at [open] and the one that closes it. */
    private fun arguments(text: String, open: Int): String {
        var depth = 0
        for (index in open..text.lastIndex) {
            when (text[index]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return text.substring(open, index)
            }
        }
        return text.substring(open)
    }

    private companion object {
        const val SourceRoot = "src/main/kotlin/tech/mmarca/openvitals"
        val Control = Regex("""(?<![\w.])(Switch|Checkbox|RadioButton)\(""")
        val NullHandler = Regex("""on(CheckedChange|Click)\s*=\s*null""")
    }
}
