package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModePlaceTest {

    private val text = "one\ntwo\r\nthree\nfour"

    @Test
    fun `a line and its starting byte name the same place, CRLF included`() {
        assertEquals(0L, ModePlace.byteOfLine(text, 0))
        assertEquals(4L, ModePlace.byteOfLine(text, 1))
        assertEquals(9L, ModePlace.byteOfLine(text, 2))
        assertEquals(15L, ModePlace.byteOfLine(text, 3))
        for (line in 0..3) assertEquals(line, ModePlace.lineOfByte(text, ModePlace.byteOfLine(text, line)))
        // A byte inside a line is on that line.
        assertEquals(2, ModePlace.lineOfByte(text, 11L))
        // Past the end, the last line; before the start, the first.
        assertEquals(3, ModePlace.lineOfByte(text, 10_000L))
        assertEquals(0, ModePlace.lineOfByte(text, -5L))
    }

    @Test
    fun `characters are counted as their UTF-8 bytes`() {
        // é is two bytes, € three, an emoji four.
        val wide = "é€😀\nnext"
        assertEquals(10L, ModePlace.byteOfLine(wide, 1))
        assertEquals(1, ModePlace.lineOfByte(wide, 10L))
        assertEquals(0, ModePlace.lineOfByte(wide, 9L))
    }

    @Test
    fun `a source line lands on the block it is in`() {
        // Blocks starting on lines 0, 2, 5 and 9.
        val lines = listOf(0, 2, 5, 9)
        assertEquals(0, ModePlace.blockOfLine(lines, 1))
        assertEquals(1, ModePlace.blockOfLine(lines, 2))
        assertEquals(2, ModePlace.blockOfLine(lines, 8))
        assertEquals(3, ModePlace.blockOfLine(lines, 400))
        assertEquals(-1, ModePlace.blockOfLine(emptyList(), 3))
    }

    @Test
    fun `fractions of a web page map to lines and back`() {
        assertEquals(50, ModePlace.lineOfFraction(0.5f, 101))
        assertEquals(0.5f, ModePlace.fractionOfLine(50, 101), 0.0001f)
        assertEquals(0, ModePlace.lineOfFraction(0.7f, 1))
    }

    @Test
    fun `a carried place is taken once`() {
        ModePlace.carry("local:///a.md", 120L)
        assertEquals(120L, ModePlace.take("local:///a.md"))
        assertNull(ModePlace.take("local:///a.md"))
    }
}
