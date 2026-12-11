package dev.niccc2007.filet.ui.dialogs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Two faults of the same kind, a shape of the code rather than a value, so read from source.
 *
 * A dialogue field draws its input from ONE place, whether or not an end (a suffix, an eye) is
 * shown. Bug identified here: two branches of an `if` each drew the input, so a suffix that came
 * or went moved the text field to the other branch, Compose built it again from nothing, and the
 * new one had no focus: New file's keyboard closed mid-word when a dot was typed.
 *
 * And the light on a row just made waits on the pane's StateFlow as a Flow. Bug identified
 * here: it waited through `snapshotFlow`, which only notices Compose state, so it never heard the
 * scroll finish and always waited out its timeout.
 */
class FieldFrameShapeTest {

    private fun source(rel: String): String {
        val roots = listOf(File("src/main/java"), File("app/src/main/java"))
        val root = roots.first { File(it, "dev/niccc2007/filet").isDirectory }
        return File(root, "dev/niccc2007/filet/$rel").readText()
    }

    private fun code(s: String) = s.lines().filterNot { it.trimStart().startsWith("//") }.joinToString("\n")

    @Test
    fun `a dialogue field draws its input from exactly one place`() {
        val src = source("ui/dialogs/DlgKit.kt")
        val start = src.indexOf("private fun FieldFrame(")
        assertTrue("FieldFrame not found - has it moved?", start >= 0)
        val bodyStart = src.indexOf(") {", src.indexOf("input: @Composable", start)) + 3
        val end = src.indexOf("\n}\n", bodyStart)
        assertEquals("input(...) call sites inside FieldFrame", 1, Regex("""\binput\(""").findAll(code(src.substring(bodyStart, end))).count())
    }

    @Test
    fun `nothing waits on a pane's StateFlow through snapshotFlow`() {
        val src = code(source("browser/PaneView.kt"))
        assertFalse(Regex("""snapshotFlow\s*\{[^}]*pane\.state\.value""").containsMatchIn(src))
    }
}
