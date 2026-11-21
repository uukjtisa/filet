package dev.niccc2007.filet.playback

import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** A playlist follows its tracks when they are renamed or moved, and the hold menu's gates. */
class PlaylistFollowTest {

    private fun p(path: String) = VPath.of("local", path)
    private val a = p("/Music/a.mp3")
    private val b = p("/Music/b.mp3")
    private val deep = p("/Music/Road/c.mp3")
    private val list = Playlist(id = "p", name = "Mix", tracks = listOf(a, deep, b))

    @Test fun a_renamed_track_keeps_its_place() {
        val renamed = p("/Music/a (live).mp3")
        assertEquals(listOf(renamed, deep, b), list.rebased(mapOf(a to renamed)).tracks)
    }

    @Test fun a_track_under_a_moved_folder_moves_with_it() {
        val moved = list.rebased(mapOf(p("/Music/Road") to p("/Sorted/Road trip")))
        assertEquals(listOf(a, p("/Sorted/Road trip/c.mp3"), b), moved.tracks)
    }

    @Test fun a_folder_whose_name_only_starts_the_same_is_left_alone() {
        val near = Playlist(id = "p", name = "Mix", tracks = listOf(p("/Music/Roadhouse/d.mp3")))
        assertSame(near, near.rebased(mapOf(p("/Music/Road") to p("/Elsewhere/Road"))))
    }

    @Test fun nothing_that_moved_is_in_the_list_leaves_it_as_it_was() {
        assertSame(list, list.rebased(mapOf(p("/Other/x.mp3") to p("/Other/y.mp3"))))
        assertSame(list, list.rebased(emptyMap()))
    }

    @Test fun a_track_moved_into_the_locker_leaves_the_list() {
        val sealed = VPath(LockerPaths.SCHEME, "/a.mp3")
        assertEquals(listOf(deep, b), list.rebased(mapOf(a to sealed)).tracks)
    }

    @Test fun a_track_landing_on_one_the_list_holds_is_kept_once_in_the_earlier_place() {
        assertEquals(listOf(b, deep), list.rebased(mapOf(a to b)).tracks)
    }

    @Test fun a_move_across_schemes_carries_the_scheme() {
        val share = VPath.of("smb", "/nas/Music/a.mp3")
        assertEquals(share, list.rebased(mapOf(a to share)).tracks.first())
    }

    @Test fun the_hold_menu_offers_what_the_list_can_do() {
        val made = PlaylistHoldRows.of(size = 3, builtIn = false)
        assertEquals(listOf(PlaylistHoldRows.PLAY, PlaylistHoldRows.SHUFFLE, PlaylistHoldRows.RENAME, PlaylistHoldRows.OPEN), made.quick)
        assertEquals(listOf(PlaylistHoldRows.BEAT_MAPS, PlaylistHoldRows.DELETE), made.rest)

        val favourites = PlaylistHoldRows.of(size = 3, builtIn = true)
        assertEquals(listOf(PlaylistHoldRows.PLAY, PlaylistHoldRows.SHUFFLE, PlaylistHoldRows.OPEN), favourites.quick)
        assertEquals(listOf(PlaylistHoldRows.BEAT_MAPS), favourites.rest)

        val empty = PlaylistHoldRows.of(size = 0, builtIn = false)
        assertEquals(listOf(PlaylistHoldRows.RENAME, PlaylistHoldRows.OPEN), empty.quick)
        assertEquals(listOf(PlaylistHoldRows.DELETE), empty.rest)
    }

    @Test fun the_running_time_is_said_only_when_every_length_is_known() {
        assertEquals(330_000L, PlaylistHoldRows.runsFor(listOf(200_000L, 130_000L)))
        assertNull(PlaylistHoldRows.runsFor(listOf(200_000L, 0L)))
        assertNull(PlaylistHoldRows.runsFor(emptyList()))
    }
}
