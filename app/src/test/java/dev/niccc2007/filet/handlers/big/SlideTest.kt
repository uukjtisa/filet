package dev.niccc2007.filet.handlers.big

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The window's place and when it moves. Bug identified here: a window built from just before the
 * point put the point near its top edge, so the scroll to it asked for a window further up, then
 * further down, without end, after every drag of the rail.
 */
class SlideTest {

    @Test
    fun `a window is centred on the point, and starts at the file's start near it`() {
        assertEquals(10_000_000L - Slide.SIZE / 2, Slide.startFor(10_000_000L))
        assertEquals(0L, Slide.startFor(1_000L))
    }

    @Test
    fun `a centred window of rows a thousand characters long does not move again`() {
        // A one-line file wrapped into rows of 1,000: about 262 rows, the point in the middle.
        val rows = Slide.SIZE / 1_000
        val first = rows / 2
        assertFalse(Slide.needed(first, first + 30, rows, moreAbove = true, moreBelow = true))
    }

    @Test
    fun `near an end with more beyond it the window moves, at the file's ends it does not`() {
        assertTrue(Slide.needed(5, 35, 262, moreAbove = true, moreBelow = true))
        assertTrue(Slide.needed(220, 250, 262, moreAbove = true, moreBelow = true))
        assertFalse(Slide.needed(5, 35, 262, moreAbove = false, moreBelow = true))
        assertFalse(Slide.needed(220, 250, 262, moreAbove = true, moreBelow = false))
    }

    @Test
    fun `a window holds the point, and the file's last byte counts as held at its end`() {
        assertTrue(Slide.holds(100, 200, 150, 1_000))
        assertFalse(Slide.holds(100, 200, 200, 1_000))
        assertTrue(Slide.holds(800, 1_000, 1_000, 1_000))
    }
}
