package dev.niccc2007.filet.ui.dialogs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A list to tick in a dialogue: what a search shows, and what All and None do to it. */
class CheckListTest {

    private val names = listOf("IMG_001.jpg", "notes.txt", "IMG_002.JPG", "song.mp3")

    @Test fun `a search shows the names holding it, whatever the case, and a blank one shows all`() {
        assertEquals(listOf(0, 2), CheckList.shown(names, "img"))
        assertEquals(listOf(0, 1, 2, 3), CheckList.shown(names, "  "))
        assertEquals(emptyList<Int>(), CheckList.shown(names, "zzz"))
    }

    @Test fun `None during a search takes out only what was found, and ticks outlive the search`() {
        val all = names.indices.toSet()
        val found = CheckList.shown(names, "img")
        val kept = CheckList.flip(all, found)
        assertEquals(setOf(1, 3), kept)
        // The search cleared: the two found are still out.
        assertFalse(CheckList.allOn(kept, CheckList.shown(names, "")))
        // All on the found ones puts them back.
        assertEquals(all, CheckList.flip(kept, found))
    }

    @Test fun `All with nothing on show changes nothing`() {
        assertFalse(CheckList.allOn(setOf(1), emptyList()))
        assertEquals(setOf(1), CheckList.flip(setOf(1), emptyList()))
    }

    @Test fun `the count says how many are ticked`() {
        assertEquals("All 100 ticked", CheckList.count(100, 100))
        assertEquals("98 of 100 ticked", CheckList.count(98, 100))
        assertTrue(CheckList.SEARCH_FROM in 5..12)
    }
}
