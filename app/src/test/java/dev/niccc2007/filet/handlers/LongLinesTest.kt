package dev.niccc2007.filet.handlers

import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A long line is coloured flat, and only a huge one stays plain. See [LongLines]. */
class LongLinesTest {
    @Test
    fun `a minified one-line file is coloured, flat past 20,000 characters`() {
        assertTrue(LongLines.coloured(395_500))
        assertFalse(LongLines.flat(20_000))
        assertTrue(LongLines.flat(20_001))
        assertTrue(LongLines.flat(395_500))
    }

    @Test
    fun `only a line past a million characters stays plain`() {
        assertTrue(LongLines.coloured(1_000_000))
        assertFalse(LongLines.coloured(1_000_001))
    }

    @Test
    fun `flattening keeps the colour and drops bold and italic, the width changers`() {
        val keyword = TextStyle.makeStyle(EditorColorScheme.KEYWORD, 0, true, false, false)
        val comment = TextStyle.makeStyle(EditorColorScheme.COMMENT, 0, false, true, false)
        assertEquals(TextStyle.makeStyle(EditorColorScheme.KEYWORD), LongLines.flatten(keyword))
        assertEquals(TextStyle.makeStyle(EditorColorScheme.COMMENT), LongLines.flatten(comment))
        val plain = TextStyle.makeStyle(EditorColorScheme.LITERAL)
        assertEquals(plain, LongLines.flatten(plain))
        assertFalse(TextStyle.isBold(LongLines.flatten(keyword)))
    }
}
