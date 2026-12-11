package dev.niccc2007.filet.handlers.big

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The window's place and when it moves. Bug identified here: a window built from just before the
 * point put the point near its top edge, so the scroll to it asked for a window further up, then
 * further down, without end, after every drag of the rail. Then a move in the middle of a scroll
 * cut the fling and put the screen back at the start of a wrapped line: the move waits for the
 * scroll to stop unless the screen is about to hit the window's end.
 */
class SlideTest {

    @Test
    fun `a window is centred on the point, and starts at the file's start near it`() {
        assertEquals(10_000_000L - Slide.SIZE / 2, Slide.startFor(10_000_000L))
        assertEquals(0L, Slide.startFor(1_000L))
    }

    @Test
    fun `a centred window never asks to move, however tall the text is`() {
        val view = 2_000
        for (content in listOf(10_000, 40_000, 260_000)) {
            val max = content - view
            val middle = content / 2
            assertEquals("content $content", Slide.Need.NONE, Slide.needed(middle, max, view, moreAbove = true, moreBelow = true))
        }
    }

    @Test
    fun `within a screen of an end it moves now, within two once the scroll stops`() {
        val view = 2_000
        val max = 200_000
        assertEquals(Slide.Need.NOW, Slide.needed(500, max, view, moreAbove = true, moreBelow = true))
        assertEquals(Slide.Need.SOON, Slide.needed(3_000, max, view, moreAbove = true, moreBelow = true))
        assertEquals(Slide.Need.NOW, Slide.needed(max - 500, max, view, moreAbove = true, moreBelow = true))
        assertEquals(Slide.Need.NONE, Slide.needed(500, max, view, moreAbove = false, moreBelow = true))
    }

    @Test
    fun `a window holds the point, and the file's last byte counts as held at its end`() {
        assertTrue(Slide.holds(100, 200, 150, 1_000))
        assertFalse(Slide.holds(100, 200, 200, 1_000))
        assertTrue(Slide.holds(800, 1_000, 1_000, 1_000))
    }
}
