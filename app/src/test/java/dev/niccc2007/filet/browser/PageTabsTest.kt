package dev.niccc2007.filet.browser

import dev.niccc2007.filet.browser.PageTabs.Where
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where a page opens (#81): the tab it is open in, a new tab beside, or the current tab. */
class PageTabsTest {

    private val home = PageId(PaneKind.HOME)
    private val settings = PageId(PaneKind.SETTINGS)
    private val tools = PageId(PaneKind.TOOLS)
    private val activity = PageId(PaneKind.ACTIVITY)
    private val audio = PageId(PaneKind.CATEGORY, category = "audio")
    private val photos = PageId(PaneKind.CATEGORY, category = "photos")
    private fun folder(p: String) = PageId(PaneKind.FOLDER, folder = p)

    @Test
    fun `a page not open anywhere opens beside the current tab with the setting on`() {
        val shown = listOf(home, folder("/sdcard/Download"), tools)
        assertEquals(Where.Beside(2), PageTabs.where(shown, current = 1, wanted = settings, newTab = true))
    }

    @Test
    fun `with the setting off it replaces the current tab's page, as it always did`() {
        val shown = listOf(home, folder("/sdcard/Download"))
        assertEquals(Where.Here, PageTabs.where(shown, current = 1, wanted = settings, newTab = false))
    }

    @Test
    fun `a page open in another tab is switched to, whatever the setting`() {
        val shown = listOf(folder("/sdcard"), settings, folder("/sdcard/DCIM"))
        for (newTab in listOf(true, false)) {
            assertEquals(Where.Switch(1), PageTabs.where(shown, current = 2, wanted = settings, newTab = newTab))
        }
    }

    @Test
    fun `a page the current tab shows opens there again`() {
        val shown = listOf(folder("/sdcard"), settings, settings)
        assertEquals(Where.Here, PageTabs.where(shown, current = 2, wanted = settings, newTab = true))
    }

    @Test
    fun `of several tabs with the page, the nearest, and of two as near the one before`() {
        val shown = listOf(activity, home, home, folder("/sdcard"), home, activity)
        // Tabs 2 and 4 are both one away from 3: the one before wins; tab 1 is further.
        assertEquals(Where.Switch(2), PageTabs.where(shown, current = 3, wanted = home, newTab = true))
        assertEquals(Where.Switch(4), PageTabs.where(shown, current = 5, wanted = home, newTab = true))
        assertEquals(Where.Switch(0), PageTabs.where(shown, current = 1, wanted = activity, newTab = true))
        val even = listOf(tools, folder("/sdcard"), tools)
        assertEquals(Where.Switch(0), PageTabs.where(even, current = 1, wanted = tools, newTab = true))
    }

    @Test
    fun `a folder place stays in the current tab, even when a tab shows it already`() {
        val shown = listOf(folder("/storage/1234-ABCD"), home)
        for (newTab in listOf(true, false)) {
            assertEquals(Where.Here, PageTabs.where(shown, current = 1, wanted = folder("/storage/1234-ABCD"), newTab = newTab))
            assertEquals(Where.Here, PageTabs.where(shown, current = 1, wanted = folder("/sdcard"), newTab = newTab))
        }
    }

    @Test
    fun `categories are pages of their own`() {
        val shown = listOf(folder("/sdcard"), audio)
        assertEquals(Where.Switch(1), PageTabs.where(shown, current = 0, wanted = audio, newTab = true))
        assertEquals(Where.Beside(1), PageTabs.where(shown, current = 0, wanted = photos, newTab = true))
    }

    @Test
    fun `a pane that is not a tab, or a tab whose page is unknown, never takes a page`() {
        val shown = listOf(null, home)
        assertEquals(Where.Here, PageTabs.where(shown, current = -1, wanted = settings, newTab = true))
        assertEquals(Where.Beside(1), PageTabs.where(shown, current = 0, wanted = settings, newTab = true))
    }

    @Test
    fun `a new tab moves every pointer from its place on, and none before it`() {
        assertEquals(1, PageTabs.shifted(1, at = 2))
        assertEquals(3, PageTabs.shifted(2, at = 2))
        assertEquals(5, PageTabs.shifted(4, at = 2))
        assertEquals(-1, PageTabs.shifted(-1, at = 0))
    }

    @Test
    fun `back from a page's tab goes to its opener, counted after the page's tab is closed`() {
        assertEquals(1, PageTabs.backTo(me = 2, opener = 1))
        assertEquals(3, PageTabs.backTo(me = 1, opener = 4))
        assertEquals(0, PageTabs.backTo(me = 3, opener = 0))
    }

    @Test
    fun `back with no opener to go to does what it did`() {
        assertNull(PageTabs.backTo(me = 2, opener = -1))
        assertNull(PageTabs.backTo(me = -1, opener = 0))
        assertNull(PageTabs.backTo(me = 1, opener = 1))
    }

    @Test
    fun `a new tab goes at the end unless the setting puts it beside the current one`() {
        assertEquals(5, PageTabs.addAt(current = 1, size = 5, beside = false))
        assertEquals(2, PageTabs.addAt(current = 1, size = 5, beside = true))
        assertEquals(5, PageTabs.addAt(current = 4, size = 5, beside = true))
    }

    @Test
    fun `with no current tab a new one goes at the end`() {
        assertEquals(3, PageTabs.addAt(current = -1, size = 3, beside = true))
        assertEquals(0, PageTabs.addAt(current = -1, size = 0, beside = true))
    }
}
