package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the bar goes beside the side bar: decided by the window's shape, not by whether the device
 * is a phone. A tablet turned sideways had the side bar and no bar, so In landscape did nothing on
 * it.
 */
class LandscapeBarTest {

    /** As BrowserScreen decides it: the side bar shows from `RAIL_AT_DP` (720 dp) of width. */
    private fun wide(widthDp: Int) = widthDp >= 720

    /** The place for a window of [w] x [h] dp, for every choice, or null when none is drawn. */
    private fun place(w: Int, h: Int): List<BarPlace?> =
        BarPlace.entries.map { LandscapeBar.placeFor(wide(w), w, h, it) }

    private val every = BarPlace.entries.toList()
    private val none = BarPlace.entries.map { null }

    @Test
    fun `a phone turned sideways gets the chosen place, as it did`() {
        assertEquals(every, place(891, 411))
        assertEquals(every, place(780, 360))
    }

    @Test
    fun `a tablet turned sideways gets it too`() {
        // An 11-inch tablet such as the Honor Pad, and the smallest tablet width.
        assertEquals(every, place(1280, 800))
        assertEquals(every, place(1067, 600))
        assertEquals(every, place(960, 600))
    }

    @Test
    fun `a tablet upright has the side bar and no bar, as before`() {
        assertEquals(none, place(800, 1280))
        assertEquals(none, place(720, 1100))
    }

    @Test
    fun `a window too narrow for the side bar has the bottom bar instead, sideways or not`() {
        // A phone upright, a small phone sideways, and an upright tablet under the side bar's width.
        assertEquals(none, place(411, 891))
        assertEquals(none, place(640, 360))
        assertEquals(none, place(600, 960))
    }

    @Test
    fun `an unfolded foldable follows the same rule either way`() {
        assertEquals(every, place(841, 701))
        assertEquals(none, place(768, 841))
        // Too narrow for the side bar upright: the bottom bar.
        assertEquals(none, place(701, 841))
    }

    @Test
    fun `a split-screen or freeform window is judged by its own size, not the display's`() {
        // Half of a sideways tablet: upright, under the side bar's width.
        assertEquals(none, place(640, 800))
        // Two thirds of it: wide and sideways.
        assertEquals(every, place(853, 800))
        // Half of a sideways phone.
        assertEquals(none, place(445, 411))
        // Freeform windows on a tablet.
        assertEquals(every, place(900, 500))
        assertEquals(none, place(500, 900))
    }

    @Test
    fun `a square window is not sideways`() {
        assertFalse(LandscapeBar.sideways(800, 800))
        assertTrue(LandscapeBar.sideways(801, 800))
        assertFalse(LandscapeBar.sideways(800, 801))
        assertEquals(none, place(800, 800))
    }

    @Test
    fun `nothing is drawn beside a side bar that is not shown`() {
        assertNull(LandscapeBar.placeFor(wide = false, widthDp = 1280, heightDp = 800, chosen = BarPlace.DOCK_LEFT))
    }
}
