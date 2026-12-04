package dev.niccc2007.filet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastQueueTest {

    private fun t(i: Int, name: String = "song $i.mp3") =
        Track("local:///storage/emulated/0/Music/$name", name, Medium.AUDIO, "Song $i", "Artist", null)

    @Test
    fun `a queue comes back as it was, on the same track`() {
        val saved = LastQueue.Saved(listOf(t(1), t(2), t(3)), 1, asAudio = false, from = "Playlist: Drive")
        assertEquals(saved, LastQueue.decode(LastQueue.encode(saved)))
    }

    @Test
    fun `the playlist a queue came from comes back, and a file from before it reads as none`() {
        val saved = LastQueue.Saved(listOf(t(1), t(2)), 0, asAudio = false, from = "Drive", fromId = "pl-abc-3")
        assertEquals(saved, LastQueue.decode(LastQueue.encode(saved)))
        // The header before the id was added: four fields.
        val old = "v1\t0\t0\tDrive\n" + LastQueue.encode(saved).substringAfter('\n')
        assertEquals(null, LastQueue.decode(old)!!.fromId)
    }

    @Test
    fun `tabs, newlines and backslashes in names survive`() {
        val odd = t(1, "a\tb\\c\nd.mp3")
        val saved = LastQueue.Saved(listOf(odd), 0, asAudio = true, from = "x\ty")
        assertEquals(saved, LastQueue.decode(LastQueue.encode(saved)))
    }

    @Test
    fun `a long queue keeps the stretch around its track, still on that track`() {
        val all = (0 until LastQueue.KEEP + 500).map { t(it) }
        val back = LastQueue.decode(LastQueue.encode(LastQueue.Saved(all, LastQueue.KEEP + 400, false, "")))!!
        assertEquals(LastQueue.KEEP, back.tracks.size)
        assertEquals(all[LastQueue.KEEP + 400], back.tracks[back.index])
    }

    @Test
    fun `damaged or foreign files read as nothing`() {
        assertNull(LastQueue.decode(""))
        assertNull(LastQueue.decode("v9\t0\t0\t\nx\ty\tAUDIO\tt\t\t\n"))
        assertNull(LastQueue.decode("v1\t0\t0\t\n"))
    }

    @Test
    fun `only a press that means play starts the last queue, once`() {
        assertTrue(MediaButtons.startsCold(MediaButtons.KEYCODE_MEDIA_PLAY_PAUSE, down = true, repeat = 0))
        assertTrue(MediaButtons.startsCold(MediaButtons.KEYCODE_MEDIA_PLAY, down = true, repeat = 0))
        assertTrue(MediaButtons.startsCold(MediaButtons.KEYCODE_HEADSETHOOK, down = true, repeat = 0))
        assertFalse("the release", MediaButtons.startsCold(MediaButtons.KEYCODE_MEDIA_PLAY_PAUSE, down = false, repeat = 0))
        assertFalse("held down", MediaButtons.startsCold(MediaButtons.KEYCODE_MEDIA_PLAY, down = true, repeat = 1))
        assertFalse(MediaButtons.startsCold(MediaButtons.KEYCODE_MEDIA_NEXT, down = true, repeat = 0))
        assertFalse(MediaButtons.startsCold(MediaButtons.KEYCODE_MEDIA_PAUSE, down = true, repeat = 0))
    }
}
