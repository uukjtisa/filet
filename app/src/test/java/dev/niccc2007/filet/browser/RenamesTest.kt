package dev.niccc2007.filet.browser

import dev.niccc2007.filet.shortcuts.ShortcutIcon
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What an older build stored under a name since changed reads as the new name: a saved tab, a bar
 * slot, a hold-menu choice, a pinned icon. Playlists became Music on 2026-12-05.
 */
class RenamesTest {

    @Test
    fun `the old kind, tab id and screen keys read as Music's`() {
        assertEquals("MUSIC", Renames.paneKind("PLAYLISTS"))
        assertEquals("music", Renames.tabId("playlists"))
        assertEquals("music", Renames.key("playlists"))
        assertEquals("music.open", Renames.key("playlists.open"))
    }

    @Test
    fun `a name that was never renamed is left alone`() {
        assertEquals("FOLDER", Renames.paneKind("FOLDER"))
        assertEquals("teleport", Renames.paneKind("teleport"))
        assertEquals("bookmarks", Renames.tabId("bookmarks"))
        assertEquals("local:///storage/emulated/0/Music", Renames.key("local:///storage/emulated/0/Music"))
        assertEquals("search", Renames.tabRoute("search"))
        assertEquals("action:SEARCH", Renames.tabRoute("action:SEARCH"))
        assertEquals("tab:files", Renames.tabRoute("tab:files"))
    }

    @Test
    fun `only the page's title is renamed, and only on its own kind`() {
        assertEquals("Music", Renames.title(PaneKind.MUSIC, "Playlists"))
        assertEquals("Road trip", Renames.title(PaneKind.MUSIC, "Road trip"))
        assertNull(Renames.title(PaneKind.MUSIC, null))
        // A folder someone called Playlists is a folder, not the page.
        assertEquals("Playlists", Renames.title(PaneKind.FOLDER, "Playlists"))
    }

    @Test
    fun `a stored tab route reads under the new id`() {
        assertEquals("tab:music", Renames.tabRoute("tab:playlists"))
        assertEquals("tab:music", Renames.tabRoute("tab:music"))
    }

    @Test
    fun `a pin still named as it was offered takes the new name, a name typed by hand stays`() {
        assertEquals("Filet Music", Renames.pinName("playlists", "Filet Playlists"))
        assertEquals("Music", Renames.pinName("playlists", "Playlists"))
        assertEquals("Gym", Renames.pinName("playlists", "Gym"))
        // The name only means the tab's default on a shortcut to that tab.
        assertEquals("Filet Playlists", Renames.pinName("bookmarks", "Filet Playlists"))
        assertEquals("Filet Music", Renames.pinName("music", "Filet Music"))
    }

    @Test
    fun `a tab saved as Playlists comes back as Music, with its place in the list and its open playlist`() {
        val old = JSONObject(
            """{"kind":"PLAYLISTS","path":"","title":"Playlists",
               "places":[{"p":"playlists","list":{"i":7,"o":12}}],
               "kept":{"playlists.open":"pl-3","view":"grid"},
               "back":[{"kind":"PLAYLISTS","path":"","title":"Playlists"}]}"""
        )
        val r = TabCodec.decode(old)!!
        assertEquals(PaneKind.MUSIC, r.kind)
        assertEquals("Music", r.title)
        assertEquals(listOf("music"), r.places.map { it.first })
        assertEquals(ScrollMemory.Mark(7, 12), r.places.single().second.list)
        assertEquals(mapOf("music.open" to "pl-3", "view" to "grid"), r.kept)
        assertEquals(PaneKind.MUSIC, r.back.single().kind)
        // Written back under the new names only.
        val again = TabCodec.encode(r).toString()
        assertEquals(false, again.contains("PLAYLISTS") || again.contains("playlists"))
    }

    @Test
    fun `the tab, its bar slot and its icon drawing are found by the old id`() {
        assertEquals(TabTarget.MUSIC, TabTarget.byId("playlists"))
        assertEquals(TabTarget.MUSIC, TabTarget.byId("music"))
        assertEquals(BarItem.MUSIC, BarItem.byId("playlists"))
        assertEquals(ShortcutIcon.Drawing("music"), ShortcutIcon.parse("art:playlists"))
    }
}
