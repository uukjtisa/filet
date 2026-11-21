package dev.niccc2007.filet.playback

import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Playlists are saved in plain settings, so no Locker track is ever kept in one. */
class PlaylistLockerTest {

    private val song = VPath.of("local", "/Music/a.mp3")
    private val sealed = VPath(LockerPaths.SCHEME, "/Voice/memo.m4a")
    private val empty = Playlist(id = "p", name = "Mix", tracks = emptyList())

    @Test fun a_locker_track_is_never_added() {
        assertEquals(emptyList<VPath>(), empty.plus(sealed).tracks)
        assertEquals(listOf(song), empty.plusAll(listOf(sealed, song, sealed)).tracks)
    }

    @Test fun keeps_says_which() {
        assertTrue(Playlist.keeps(song))
        assertFalse(Playlist.keeps(sealed))
    }
}
