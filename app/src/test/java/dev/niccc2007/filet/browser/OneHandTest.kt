package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneHandTest {

    @Test
    fun `sideways the mode steps aside unless sideways too is on`() {
        assertTrue(OneHand.on(mode = true, sideways = false, sidewaysToo = false))
        assertFalse(OneHand.on(mode = true, sideways = true, sidewaysToo = false))
        assertTrue(OneHand.on(mode = true, sideways = true, sidewaysToo = true))
        assertFalse(OneHand.on(mode = false, sideways = false, sidewaysToo = true))
    }

    @Test
    fun `every kind with a list starts low, and the viewfinder does not`() {
        for (kind in PaneKind.entries) {
            val expected = if (kind == PaneKind.SCAN) ThumbBand.NONE else ThumbBand.BAND
            assertEquals(kind.name, expected, thumbPlan(kind))
        }
    }

    @Test
    fun `the bottom stack for each choice`() {
        val off = OneHand.stack(on = false, bottom = ReachBottom.ONE_BAR)
        assertTrue(off.strip); assertFalse(off.tabCount); assertTrue(off.refreshInBar); assertFalse(off.searchInBar)

        val four = OneHand.stack(on = true, bottom = ReachBottom.FOUR_ROWS)
        assertEquals(off, four)

        val tabs = OneHand.stack(on = true, bottom = ReachBottom.TABS_IN_PATH)
        assertFalse(tabs.strip); assertTrue(tabs.tabCount); assertTrue(tabs.menuInBar); assertTrue(tabs.refreshInBar); assertFalse(tabs.searchInBar)

        val one = OneHand.stack(on = true, bottom = ReachBottom.ONE_BAR)
        assertFalse(one.strip); assertTrue(one.tabCount); assertTrue(one.menuInBar); assertFalse(one.refreshInBar); assertTrue(one.searchInBar)
    }

    @Test
    fun `one bar folds the pane header away only while the bar can say what it says`() {
        fun shown(split: Boolean = false, searching: Boolean = false, home: Boolean = false, archive: Boolean = false) =
            OneHand.paneHeaderShown(true, ReachBottom.ONE_BAR, split, searching, home, archive)
        assertFalse(shown())
        assertTrue(shown(split = true))
        assertTrue(shown(searching = true))
        assertTrue(shown(home = true))
        assertTrue(shown(archive = true))
        // Every other choice, and the mode off, always draw it.
        assertTrue(OneHand.paneHeaderShown(true, ReachBottom.TABS_IN_PATH, false, false, false, false))
        assertTrue(OneHand.paneHeaderShown(false, ReachBottom.ONE_BAR, false, false, false, false))
    }

    @Test
    fun `the band is half the viewport, never shorter than its header, except compact`() {
        // 600 dp viewport: half is 300.
        assertEquals(300f, OneHand.bandDp(true, ReachSpace.HEADER, 600f, 200f), 0.01f)
        // A header taller than half wins: the header is never cut.
        assertEquals(320f, OneHand.bandDp(true, ReachSpace.HEADER, 600f, 320f), 0.01f)
        assertEquals(200f, OneHand.bandDp(true, ReachSpace.COMPACT, 600f, 200f), 0.01f)
        // Pull down opens to the half, whatever the header is.
        assertEquals(300f, OneHand.bandDp(true, ReachSpace.PULL, 600f, 400f), 0.01f)
        assertEquals(0f, OneHand.bandDp(false, ReachSpace.HEADER, 600f, 200f), 0.01f)
        // The gap's own floor still holds on a short viewport: three rows of list kept under it.
        assertEquals(300f - ThumbReach.KEEP_DP, OneHand.bandDp(true, ReachSpace.HEADER, 300f, 0f), 0.01f)
    }

    @Test
    fun `pull down arrives closed and takes the top pull from refresh`() {
        assertTrue(OneHand.bandOpensAtArrival(ReachSpace.HEADER))
        assertTrue(OneHand.bandOpensAtArrival(ReachSpace.COMPACT))
        assertFalse(OneHand.bandOpensAtArrival(ReachSpace.PULL))
        assertFalse(OneHand.topPullRefreshes(true, ReachSpace.PULL))
        assertTrue(OneHand.topPullRefreshes(true, ReachSpace.HEADER))
        assertTrue(OneHand.topPullRefreshes(false, ReachSpace.PULL))
    }

    @Test
    fun `a finger moving up closes the band before the list moves, and only by what it has`() {
        assertEquals(60f to -40f, OneHand.bandBefore(100f, -40f))
        assertEquals(0f to -100f, OneHand.bandBefore(100f, -250f))
        // Down, or nothing left to close: the list gets all of it.
        assertEquals(100f to 0f, OneHand.bandBefore(100f, 30f))
        assertEquals(0f to 0f, OneHand.bandBefore(0f, -30f))
    }

    @Test
    fun `only what the list could not use opens the band, up to whole`() {
        assertEquals(30f to 30f, OneHand.bandAfter(0f, 300f, 30f))
        assertEquals(300f to 20f, OneHand.bandAfter(280f, 300f, 50f))
        assertEquals(300f to 0f, OneHand.bandAfter(300f, 300f, 50f))
        assertEquals(100f to 0f, OneHand.bandAfter(100f, 300f, -50f))
    }

    @Test
    fun `the bars hide after a run of travel one way and come back after a run the other`() {
        var h = OneHand.Hide()
        h = OneHand.hideAfter(h, -10f, 24f); assertFalse(h.hidden)
        h = OneHand.hideAfter(h, -10f, 24f); assertFalse(h.hidden)
        h = OneHand.hideAfter(h, -10f, 24f); assertTrue(h.hidden)
        // More of the same changes nothing.
        h = OneHand.hideAfter(h, -50f, 24f); assertTrue(h.hidden)
        // A reading thumb's small move back does not bring them in.
        h = OneHand.hideAfter(h, 10f, 24f); assertTrue(h.hidden)
        h = OneHand.hideAfter(h, -5f, 24f); assertTrue(h.hidden)
        h = OneHand.hideAfter(h, 10f, 24f); assertTrue(h.hidden)
        h = OneHand.hideAfter(h, 20f, 24f); assertFalse(h.hidden)
    }

    @Test
    fun `a stored choice that no longer exists reads as the default`() {
        assertEquals(ReachSpace.HEADER, ReachSpace.of(null))
        assertEquals(ReachSpace.HEADER, ReachSpace.of("TITLE"))
        assertEquals(ReachSpace.PULL, ReachSpace.of("PULL"))
        assertEquals(ReachBottom.TABS_IN_PATH, ReachBottom.of("nonsense"))
        assertEquals(ReachBottom.ONE_BAR, ReachBottom.of("ONE_BAR"))
    }

    @Test
    fun `a band let go mid-drag settles by its fling, else to the nearer end`() {
        assertTrue(OneHand.bandSettlesOpen(0.2f, 900f))
        assertFalse(OneHand.bandSettlesOpen(0.9f, -900f))
        assertTrue(OneHand.bandSettlesOpen(0.6f, 0f))
        assertFalse(OneHand.bandSettlesOpen(0.4f, 100f))
    }

    @Test
    fun `filet stands in the room above the header only when it fits and the space has room`() {
        assertTrue(OneHand.lockupFits(true, ReachSpace.HEADER, 130f, 82f))
        assertTrue(OneHand.lockupFits(true, ReachSpace.PULL, 130f, 82f))
        assertFalse(OneHand.lockupFits(true, ReachSpace.COMPACT, 130f, 82f))
        assertFalse(OneHand.lockupFits(false, ReachSpace.HEADER, 130f, 82f))
        // A short phone: the room is too small to hold it with a margin.
        assertFalse(OneHand.lockupFits(true, ReachSpace.HEADER, 90f, 82f))
    }
}
