package dev.niccc2007.filet.tools

import dev.niccc2007.filet.browser.PaneKind
import dev.niccc2007.filet.browser.SpecialPanes
import dev.niccc2007.filet.browser.TabTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one list of tools, and which of them the side bar shows. */
class ToolsTest {

    @Test
    fun `every tool in the side bar's fold is on the page, grouped, with a line of its own`() {
        val all = Tools.all(trawl = true)
        val kinds = SpecialPanes.inFold(SpecialPanes.Fold.TOOLS).filter { it.seeAll == null }.map { it.kind }
        assertEquals(kinds.toSet(), all.mapNotNull { it.kind }.toSet())
        assertTrue(all.all { it.section in Tools.SECTIONS && it.desc.isNotBlank() })
        // Grouped in the page's order, each group's rows together.
        assertEquals(Tools.SECTIONS, all.map { it.section }.distinct())
        assertEquals(all.size, all.map { it.id }.distinct().size)
        assertTrue(Tools.DISK_MAP in all.map { it.id })
    }

    @Test
    fun `every tool has its own picture, but Trawl, which shows its own app icon`() {
        val all = Tools.all(trawl = true)
        assertTrue(all.filter { it.id != Tools.TRAWL }.all { it.art != null })
        assertTrue(all.first { it.id == Tools.TRAWL }.art == null)
        assertEquals(Tools.DISK_MAP, all.first { it.id == Tools.DISK_MAP }.art)
    }

    @Test
    fun `Trawl is a row only when it is installed`() {
        assertTrue(Tools.TRAWL in Tools.all(trawl = true).map { it.id })
        assertTrue(Tools.TRAWL !in Tools.all(trawl = false).map { it.id })
    }

    @Test
    fun `until the pins are changed the side bar shows Portal, Nearby, Remotes and Apps`() {
        val pinned = Tools.pinned(Tools.all(trawl = false), saved = null).map { it.kind }
        assertEquals(setOf(PaneKind.PORTAL, PaneKind.NEARBY, PaneKind.REMOTES, PaneKind.APPS), pinned.toSet())
    }

    @Test
    fun `a pin taps on and off, and every pin taken off stays off`() {
        val on = Tools.toggled(null, Tools.DISK_MAP)
        assertEquals(Tools.DEFAULT_PINS + Tools.DISK_MAP, on)
        assertEquals(Tools.DEFAULT_PINS, Tools.toggled(on, Tools.DISK_MAP))
        var none: List<String> = Tools.DEFAULT_PINS
        for (id in Tools.DEFAULT_PINS) none = Tools.toggled(none, id)
        assertEquals(emptyList<String>(), none)
        assertTrue(Tools.pinned(Tools.all(trawl = false), none).isEmpty())
    }

    @Test
    fun `a pane's pin is its tab's id, which never changes`() {
        assertEquals(TabTarget.SHARE.id, Tools.idOf(PaneKind.NEARBY))
        assertEquals(TabTarget.PORTAL.id, Tools.idOf(PaneKind.PORTAL))
    }
}
