package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Music ›'s gates. Asked 2026-11-16: Make beat maps and the other music rows were "always
 * there"; now they show only for audio, and Make beat maps only while a track has no map.
 */
class MusicRowsTest {

    @Test
    fun `nothing without audio`() {
        assertNull(MusicRows.of(SelectionShape(2), mapped = null))
        assertNull(MusicRows.of(SelectionShape(2, playable = 2, media = 2), mapped = null))
    }

    @Test
    fun `the playlist and the queue count what can play, videos included`() {
        val m = MusicRows.of(SelectionShape(4, playable = 3, media = 3, audio = 2), mapped = 0)!!
        assertEquals("Add to playlist · 3 of 4", m.playlist)
        assertEquals("Add to queue · 3 of 4", m.queue)
    }

    @Test
    fun `beat maps count the tracks without one, and go when there are none`() {
        val shape = SelectionShape(3, playable = 3, media = 3, audio = 3)
        assertEquals("Make beat maps", MusicRows.of(shape, mapped = 0)!!.beatMaps)
        assertEquals("Make beat maps · 1 of 3", MusicRows.of(shape, mapped = 2)!!.beatMaps)
        assertNull(MusicRows.of(shape, mapped = 3)!!.beatMaps)
        // Unknown is every track, as the row always was.
        assertEquals("Make beat maps", MusicRows.of(shape, mapped = null)!!.beatMaps)
        // A count past the tracks (a stale answer) still never goes below none.
        assertNull(MusicRows.of(shape, mapped = 5)!!.beatMaps)
    }
}
