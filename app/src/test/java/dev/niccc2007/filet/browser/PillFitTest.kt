package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PillFitTest {

    /** Roughly a sans face: every character a little over half the size wide. */
    private val width: (String, Float) -> Float = { s, sp -> s.length * sp * 0.55f }

    @Test
    fun `five buttons squeeze and the sixth makes the row slide`() {
        assertFalse(PillFit.slides(1))
        assertFalse(PillFit.slides(5))
        assertTrue(PillFit.slides(6))
    }

    @Test
    fun `with room every button is as wide as the widest`() {
        assertEquals(60, PillFit.cell(natural = 60, buttons = 3, gap = 6, room = 400))
    }

    @Test
    fun `short of room every button gets an equal share`() {
        // 229 wide, four gaps of 6: 205 between five buttons.
        assertEquals(41, PillFit.cell(natural = 60, buttons = 5, gap = 6, room = 229))
    }

    @Test
    fun `no buttons and no room are no width`() {
        assertEquals(0, PillFit.cell(natural = 60, buttons = 0, gap = 6, room = 229))
        assertEquals(0, PillFit.cell(natural = 60, buttons = 5, gap = 6, room = 10))
    }

    @Test
    fun `a name that fits keeps the normal size`() {
        assertEquals(LabelFit.Fit(listOf("Copy"), LabelFit.BASE), LabelFit.of("Copy", 37f, width))
    }

    @Test
    fun `a name a little too wide shrinks on one line`() {
        // "Rename" is 31.35 at 9.5; 28 of room is 8.48, rounded down to a quarter.
        val fit = LabelFit.of("Rename", 28f, width)
        assertEquals(listOf("Rename"), fit.lines)
        assertEquals(8.25f, fit.sp)
        assertTrue(width("Rename", fit.sp) <= 28f)
    }

    @Test
    fun `a long name goes to two lines at a space and is never cut`() {
        val fit = LabelFit.of("Open with", 37f, width)
        assertEquals(listOf("Open", "with"), fit.lines)
        assertEquals(LabelFit.BASE, fit.sp)
    }

    @Test
    fun `the split keeps the longer line shortest`() {
        assertEquals(listOf("Move to", "Locker"), LabelFit.of("Move to Locker", 30f, width).lines)
    }

    @Test
    fun `a tile's label at its own size wraps whole rather than losing its end`() {
        // The video player's screen tile on a tablet: "Sideways, other way" read "Sideways, oth…".
        val fit = LabelFit.of("Sideways, other way", 80f, base = 11f, floor = 9f, widthAt = width)
        assertEquals(listOf("Sideways,", "other way"), fit.lines)
        assertEquals(11f, fit.sp)
        for (line in fit.lines) assertTrue(width(line, fit.sp) <= 80f)
    }

    @Test
    fun `a tile's label that only just misses shrinks on one line, not below its floor`() {
        val fit = LabelFit.of("Upside down", 60f, base = 11f, floor = 9f, widthAt = width)
        assertEquals(listOf("Upside down"), fit.lines)
        assertTrue(fit.sp >= 9f && fit.sp < 11f)
        assertTrue(width("Upside down", fit.sp) <= 60f)
    }

    @Test
    fun `one long word is never broken, only made smaller`() {
        val fit = LabelFit.of("Bookmark", 30f, width)
        assertEquals(listOf("Bookmark"), fit.lines)
        assertTrue(fit.sp < LabelFit.FLOOR)
        assertTrue(fit.sp >= LabelFit.LEAST)
    }

    @Test
    fun `files weigh what they say`() {
        val w = SelectionWeight.of(listOf(1024L, 1024L), emptyList())
        assertEquals("2.0 KB", SelectionWeight.label(w))
    }

    @Test
    fun `a settled folder adds its total and stays exact`() {
        val w = SelectionWeight.of(listOf(1024L), listOf(FolderTotal.Settled(1024L)))
        assertEquals("2.0 KB", SelectionWeight.label(w))
    }

    @Test
    fun `a folder with only a floor makes the whole a floor`() {
        val w = SelectionWeight.of(emptyList(), listOf(FolderTotal.AtLeast(2048L)))
        assertEquals("2.0 KB+", SelectionWeight.label(w))
    }

    @Test
    fun `an unmeasured folder beside a file is a floor, not a total`() {
        val w = SelectionWeight.of(listOf(512L), listOf(FolderTotal.Unknown))
        assertEquals("512 B+", SelectionWeight.label(w))
    }

    @Test
    fun `only unmeasured folders show nothing rather than zero`() {
        assertNull(SelectionWeight.label(SelectionWeight.of(emptyList(), listOf(FolderTotal.Unknown))))
    }

    @Test
    fun `a size the listing could not read counts as nothing`() {
        assertEquals("100 B", SelectionWeight.label(SelectionWeight.of(listOf(-1L, 100L), emptyList())))
    }

    @Test
    fun `a menu over the pill sits on its right edge, just above it`() {
        val room = MenuRoom(10, 40, 710, 1500)
        val at = MenuPlace.over(anchorTop = 1300, anchorRight = 700, width = 300, height = 400, room = room, gap = 16)
        assertEquals(400, at.x)
        assertEquals(1300 - 16 - 400, at.y)
    }

    @Test
    fun `a menu over the pill never leaves the room`() {
        val room = MenuRoom(10, 40, 710, 1500)
        val tall = MenuPlace.over(anchorTop = 300, anchorRight = 200, width = 300, height = 400, room = room, gap = 16)
        assertEquals(10, tall.x)
        assertEquals(40, tall.y)
        assertEquals(1300 - 16 - 40, MenuPlace.roomOver(anchorTop = 1300, gap = 16, room = room))
        assertEquals(0, MenuPlace.roomOver(anchorTop = 20, gap = 16, room = room))
    }
}
