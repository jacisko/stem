package sk.awantech.stem.ui.theme

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Colours, corner radii and text sizes are chosen in `ui/theme/` and only referred to elsewhere. */
class HardcodedStyleTest {
    private val patterns = listOf(
        Regex("""Color\(0x"""),
        Regex("""RoundedCornerShape\([^)]*\d+(\.\d+)?\.dp"""),
        Regex("""\d\.sp\b|\d+\.sp\b"""),
    )

    private fun matches(line: String) = patterns.mapNotNull { it.find(line)?.value }

    @Test
    fun noHandPickedStylesOutsideTheTheme() {
        val root = File(System.getProperty("stem.srcDir")!!)
        val sources = root.walk()
            .filter { it.extension == "kt" }
            .map { it.relativeTo(root).invariantSeparatorsPath to it }
            .filterNot { (path, _) -> "/ui/theme/" in "/$path" }
            .toList()
        assertTrue("no sources under $root", sources.isNotEmpty())

        val hits = sources.flatMap { (path, file) ->
            file.readLines().flatMapIndexed { index, line -> matches(line).map { "$path:${index + 1}: $it" } }
        }
        assertTrue("Use the theme instead of:\n${hits.joinToString("\n")}", hits.isEmpty())
    }

    @Test
    fun patternsCatchLiteralsOnly() {
        assertTrue(matches("Color(0xFF000000)").isNotEmpty())
        assertTrue(matches("RoundedCornerShape(topStart = 4.dp)").isNotEmpty())
        assertTrue(matches("fontSize = 12.sp").isNotEmpty())
        assertFalse(matches("color = Color.White").isNotEmpty())
    }
}
