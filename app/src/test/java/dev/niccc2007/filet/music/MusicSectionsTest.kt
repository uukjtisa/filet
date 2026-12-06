package dev.niccc2007.filet.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSectionsTest {

    @Test
    fun `nothing kept is the default order, all shown`() {
        val l = MusicSections.layout(emptyList(), emptySet())
        assertEquals(listOf("playlists", "albums", "artists", "genres"), l.visible)
        assertTrue(l.hiddenOnes.isEmpty())
    }

    @Test
    fun `a kept order wins, and a section it does not name yet still shows`() {
        val l = MusicSections.layout(listOf("artists", "playlists"), setOf("playlists"))
        // A section added later (Genres) goes in after the one it follows by default.
        assertEquals(listOf("artists", "genres", "albums"), l.visible)
        assertEquals(listOf("playlists"), l.hiddenOnes)
    }

    @Test
    fun `an unknown stored layout or order falls back to the default`() {
        assertEquals(MusicLayout.SHELVES, MusicLayout.of(null))
        assertEquals(MusicLayout.SHELVES, MusicLayout.of("GRID"))
        assertEquals(MusicLayout.SWITCH, MusicLayout.of("SWITCH"))
        assertEquals(AlbumSort.DEFAULT, AlbumSort.of("nonsense"))
        assertEquals(ArtistSort.DEFAULT, ArtistSort.of(null))
    }

    @Test
    fun `the switch names the sections in caps`() {
        assertEquals("PLAYLISTS", MusicSections.label(MusicSections.PLAYLISTS))
        assertEquals("ARTISTS", MusicSections.label(MusicSections.ARTISTS))
    }

    @Test
    fun `a page id carries its album key whole, whatever is in it`() {
        val key = "arcticmonkeys" + '\u0001' + "am"
        val open = MusicOpen.album(key)
        assertEquals(key, MusicOpen.albumKey(open))
        assertNull(MusicOpen.artistKey(open))
        assertTrue(MusicOpen.isPage(open))
        assertTrue(MusicOpen.isPage(MusicOpen.CLEAN_UP))
        assertEquals("x", MusicOpen.artistKey(MusicOpen.artist("x")))
    }

    @Test
    fun `a playlist id or All Music is not one of Music's pages`() {
        assertFalse(MusicOpen.isPage("all-music"))
        assertFalse(MusicOpen.isPage("3f2a9c"))
        assertFalse(MusicOpen.isPage(null))
        assertNull(MusicOpen.albumKey("3f2a9c"))
    }
}
