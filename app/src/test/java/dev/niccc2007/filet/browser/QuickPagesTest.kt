package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages in Quick access: listed once, in the order added, and never lost when the card is hidden. */
class QuickPagesTest {

    @Test
    fun aPageInQuickAccessLeavesItsFold() {
        val ids = listOf("bin", "netcheck")
        assertFalse(QuickPages.inFold(TabTarget.BIN, ids, quickShown = true))
        assertFalse(QuickPages.inFold(TabTarget.NETCHECK, ids, quickShown = true))
        assertTrue(QuickPages.inFold(TabTarget.MUSIC, ids, quickShown = true))
    }

    @Test
    fun withQuickAccessHiddenItIsBackInItsFold() {
        assertTrue(QuickPages.inFold(TabTarget.BIN, listOf("bin"), quickShown = false))
    }

    @Test
    fun aRowWithNoPageIsAlwaysDrawn() {
        assertTrue(QuickPages.inFold(null, listOf("bin"), quickShown = true))
    }

    @Test
    fun pagesComeInTheOrderAddedAndUnknownIdsAreSkipped() {
        assertEquals(listOf(TabTarget.SETTINGS, TabTarget.BIN), QuickPages.pages(listOf("settings", "gone-page", "bin")))
    }

    @Test
    fun homeNeverJoinsItIsAlreadyThere() {
        assertFalse(QuickPages.canJoin(TabTarget.HOME))
        assertEquals(emptyList<TabTarget>(), QuickPages.pages(listOf("home")))
    }

    @Test
    fun toggleAddsAtTheEndOnceAndRemoves() {
        assertEquals(listOf("bin", "music"), QuickPages.toggled(listOf("bin"), "music", on = true))
        assertEquals(listOf("bin"), QuickPages.toggled(listOf("bin"), "bin", on = true))
        assertEquals(emptyList<String>(), QuickPages.toggled(listOf("bin"), "bin", on = false))
    }

    @Test
    fun theStoredFormRoundTrips() {
        val ids = listOf("bin", "netcheck", "settings")
        assertEquals(ids, QuickPages.decode(QuickPages.encode(ids)))
        assertEquals(emptyList<String>(), QuickPages.decode(null))
    }
}
