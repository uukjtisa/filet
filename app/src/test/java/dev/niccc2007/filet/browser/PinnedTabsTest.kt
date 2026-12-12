package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pinned tabs stay in their block: on a pin, an unpin, a drag, and Close all tabs. */
class PinnedTabsTest {

    @Test
    fun aPinnedTabJoinsTheEndOfThePinnedBlock() {
        // Two already pinned: the third goes to index 2, right after them.
        assertEquals(2, PinnedTabs.placeOnPinChange(others = 2))
        assertEquals(0, PinnedTabs.placeOnPinChange(others = 0))
    }

    @Test
    fun anUnpinnedTabGoesJustAfterThePinnedThatAreLeft() {
        // Tab 0 of three pinned is unpinned: two stay pinned, it moves to 2. Moved there with
        // movedItem, the order is [p1, p2, it, ...].
        val tabs = listOf("it", "p1", "p2", "a", "b")
        assertEquals(listOf("p1", "p2", "it", "a", "b"), tabs.movedItem(0, PinnedTabs.placeOnPinChange(others = 2)))
    }

    @Test
    fun aDraggedPinnedTabStaysAmongThePinned() {
        assertEquals(1, PinnedTabs.clampMove(from = 0, to = 4, pinned = 2, count = 6))
        assertEquals(0, PinnedTabs.clampMove(from = 1, to = 0, pinned = 2, count = 6))
    }

    @Test
    fun aDraggedUnpinnedTabNeverEntersThePinnedBlock() {
        assertEquals(2, PinnedTabs.clampMove(from = 4, to = 0, pinned = 2, count = 6))
        assertEquals(5, PinnedTabs.clampMove(from = 3, to = 5, pinned = 2, count = 6))
    }

    @Test
    fun withNothingPinnedADragIsUnchanged() {
        assertEquals(0, PinnedTabs.clampMove(from = 3, to = 0, pinned = 0, count = 4))
    }

    @Test
    fun outOfRangeIsAMoveOfNothing() {
        assertEquals(3, PinnedTabs.clampMove(from = 3, to = 9, pinned = 1, count = 4))
    }

    @Test
    fun closeAllKeepsOnlyThePinnedInOrder() {
        val tabs = listOf("p1" to true, "a" to false, "p2" to true, "b" to false)
        assertEquals(listOf("p1", "p2"), PinnedTabs.keptByCloseAll(tabs) { it.second }.map { it.first })
    }
}
