package dev.niccc2007.filet.pick

import dev.niccc2007.filet.pick.PickSpec.Want
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the pick's card appears, and what a tap on a file adds to it.
 *
 * Both of these were the same defect from two sides. The pick's chosen set used to BE a pane's
 * selection, which made the card a property of that pane: it was drawn there, it counted what was
 * selected there, and the confirm read from there. So choosing a photo from the Photos tab wrote
 * to nothing the confirm could see, the row did not light up, and walking to that tab in the
 * first place left the card - the only thing that could confirm or cancel - behind in another tab.
 */
class PickCardTest {

    private fun file(name: String) =
        VNode(VPath.of("local", "/sdcard/Pictures/$name"), isDir = false, size = 1, mtime = 0)

    private val files = PickSpec("Choose pictures", Want.FILES, PickFilter.PICTURES)
    private val one = PickSpec("Choose a picture", Want.FILE, PickFilter.PICTURES)
    private val folder = PickSpec("Choose a folder", Want.FOLDER, PickFilter.Everything)

    // ── which pane draws it ───────────────────────────────────────────────────────────────

    @Test fun `with nothing being picked there is no card anywhere`() {
        // The regression this test exists for. While the pane test was "the pick's pane is this
        // pane" it answered false by itself with no pick running, because a null pane is no
        // pane. Rewriting it as "the focused pane" lost that, and the focused pane is always
        // SOME pane - so a chooser appeared over the listing with no caller behind it, asking
        // "Choose a file" on behalf of nobody and answering to nothing.
        for (pane in listOf("a", "b")) {
            assertFalse(pane, PickCard.shownIn(focused = "a", pane = pane, shows = true, inApp = false, external = false))
        }
    }

    @Test fun `every pick follows the pane being looked at, a folder pick and a save too`() {
        // Walking off to the Photos tab, or to the tab a link should be made in, has to take the
        // question along. A folder pick pinned to its starting tab vanished on a tab switch and
        // could then be answered only from that one tab.
        assertTrue(PickCard.shownIn(focused = "photos", pane = "photos", shows = true, inApp = true, external = false))
        assertFalse(PickCard.shownIn(focused = "photos", pane = "start", shows = true, inApp = true, external = false))
    }

    @Test fun `a page nothing is picked from hides the card while it is in front`() {
        assertFalse(PickCard.shownIn(focused = "settings", pane = "settings", shows = false, inApp = true, external = false))
        assertTrue(PickCard.shows(dev.niccc2007.filet.browser.PaneKind.FOLDER))
        assertTrue(PickCard.shows(dev.niccc2007.filet.browser.PaneKind.HOME))
        assertTrue(PickCard.shows(dev.niccc2007.filet.browser.PaneKind.CATEGORY))
        assertFalse(PickCard.shows(dev.niccc2007.filet.browser.PaneKind.SETTINGS))
        assertFalse(PickCard.shows(dev.niccc2007.filet.browser.PaneKind.MUSIC))
        assertFalse(PickCard.shows(dev.niccc2007.filet.browser.PaneKind.TOOLS))
    }

    @Test fun `exactly one pane draws the card in split view`() {
        // Two cards for one question is worse than none: each would carry its own confirm and
        // only one of them would be the one that answers.
        val drawn = listOf("a", "b").count {
            PickCard.shownIn(focused = "b", pane = it, shows = true, inApp = true, external = false)
        }
        assertEquals(1, drawn)
    }

    @Test fun `another app's pick is drawn wherever it is asked`() {
        // One pane, and it is this one. `PickActivity` hosts the browser itself, so there is no
        // focused side to compare against and nothing to anchor to.
        assertTrue(PickCard.shownIn(focused = null, pane = "only", shows = true, inApp = false, external = true))
    }

    // ── what a tap adds ───────────────────────────────────────────────────────────────────

    @Test fun `a multiple pick accumulates and a second tap takes it back out`() {
        val a = file("a.jpg")
        val b = file("b.jpg")
        val after = files.chosenAfter(files.chosenAfter(emptyList(), a), b)
        assertEquals(listOf(a, b), after)
        // Untapping is the only way back out now. The row is no longer a pane selection with a
        // bar offering to clear it.
        assertEquals(listOf(b), files.chosenAfter(after, a))
    }

    @Test fun `the same file tapped twice is not chosen twice`() {
        val a = file("a.jpg")
        assertEquals(emptyList<VNode>(), files.chosenAfter(listOf(a), a))
    }

    @Test fun `a file is matched by path, not by the node it arrived as`() {
        // Every surface builds its own node for the same file - Home from a recents row with no
        // size, a category from the media store, the listing from a stat - so two nodes for one
        // file are never equal. Comparing nodes would let the same photo be chosen once per
        // screen it was tapped on.
        val fromList = file("a.jpg")
        val fromHome = VNode(fromList.path, isDir = false, size = -1, mtime = 99)
        assertEquals(emptyList<VNode>(), files.chosenAfter(listOf(fromList), fromHome))
    }

    @Test fun `a single-file pick replaces rather than accumulates`() {
        val a = file("a.jpg")
        val b = file("b.jpg")
        assertEquals(listOf(b), one.chosenAfter(listOf(a), b))
    }

    @Test fun `a folder pick takes no files`() {
        // Unreachable through the tap handler, which dims every file for a folder pick. Pinned
        // so it stays unreachable: a folder pick that quietly collected a file would confirm a
        // place while holding something else.
        val a = file("a.jpg")
        assertEquals(emptyList<VNode>(), folder.chosenAfter(emptyList(), a))
    }
}
