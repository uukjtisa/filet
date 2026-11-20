package dev.niccc2007.filet.media

import dev.niccc2007.filet.media.NoMedia.Folder
import dev.niccc2007.filet.media.NoMedia.Seen
import dev.niccc2007.filet.media.NoMedia.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The `.nomedia` rule as Android's media provider applies it. The exceptions are the point: a
 * Hide written where the provider deletes the marker would say "Hidden" and change nothing.
 */
class NoMediaTest {

    private val root = "/storage/emulated/0"

    /** The chain down to [rel], with a `.nomedia` in the folders named in [marked]. */
    private fun chain(rel: String, vararg marked: String): List<Folder> =
        NoMedia.chain("$root/$rel")!!.map { p -> Folder(p, p.removePrefix(root).trimStart('/') in marked) }

    @Test fun the_chain_runs_from_the_top_of_the_volume_down() {
        assertEquals(listOf(root, "$root/Pictures", "$root/Pictures/Old"), NoMedia.chain("$root/Pictures/Old/"))
        assertEquals(listOf("/storage/1A2B-3C4D", "/storage/1A2B-3C4D/DCIM"), NoMedia.chain("/storage/1A2B-3C4D/DCIM"))
        assertEquals(listOf(root), NoMedia.chain(root))
        // Not a volume the media index covers.
        assertNull(NoMedia.chain("/data/user/0/x"))
        assertNull(NoMedia.chain("/storage/emulated"))
        assertNull(NoMedia.chain("/storage/self/primary/DCIM"))
    }

    @Test fun a_plain_folder_is_shown_and_can_be_hidden() {
        assertEquals(Seen.Shown(canHide = true), NoMedia.folder(chain("Pictures/Old"), modern = true))
    }

    @Test fun its_own_marker_hides_it() {
        assertEquals(Seen.Hidden("$root/Pictures/Old", Why.MARKER), NoMedia.folder(chain("Pictures/Old", "Pictures/Old"), true))
    }

    @Test fun a_marker_above_hides_it_and_the_highest_is_named() {
        val c = chain("Work/A/B", "Work", "Work/A/B")
        assertEquals(Seen.Hidden("$root/Work", Why.MARKER), NoMedia.folder(c, true))
    }

    @Test fun the_standard_folders_ignore_a_marker_and_cannot_be_hidden() {
        for (name in listOf("Download", "DCIM", "Pictures", "Music", "Movies", "Documents", "download")) {
            assertEquals(name, Seen.Shown(canHide = false), NoMedia.folder(chain(name), true))
            assertEquals(name, Seen.Shown(canHide = false), NoMedia.folder(chain(name, name), true))
        }
        // Inside one, an ordinary folder again.
        assertEquals(Seen.Shown(canHide = true), NoMedia.folder(chain("Download/Old"), true))
    }

    @Test fun camera_and_screenshots_are_kept_shown_too() {
        assertEquals(Seen.Shown(false), NoMedia.folder(chain("DCIM/Camera", "DCIM/Camera"), true))
        assertEquals(Seen.Shown(false), NoMedia.folder(chain("Screenshots"), true))
        assertEquals(Seen.Shown(false), NoMedia.folder(chain("Pictures/Screenshots"), true))
        // Deeper than that, a Screenshots folder is anybody's.
        assertEquals(Seen.Shown(true), NoMedia.folder(chain("Pictures/Old/Screenshots"), true))
        assertEquals(Seen.Shown(true), NoMedia.folder(chain("DCIM/Other"), true))
    }

    @Test fun the_top_of_the_volume_ignores_a_marker() {
        assertEquals(Seen.Shown(canHide = false), NoMedia.folder(listOf(Folder(root, marked = true)), true))
        assertEquals(Seen.Shown(canHide = true), NoMedia.folder(chain("Old", ""), true))
    }

    @Test fun before_android_11_there_are_no_exceptions() {
        assertEquals(Seen.Shown(canHide = true), NoMedia.folder(chain("Download"), modern = false))
        assertEquals(Seen.Hidden("$root/Download", Why.MARKER), NoMedia.folder(chain("Download/Old", "Download"), false))
    }

    @Test fun a_dot_name_hides_and_wins_over_a_marker() {
        assertEquals(Seen.Hidden("$root/.stuff", Why.DOT), NoMedia.folder(chain(".stuff/pics"), true))
        // Showing Work would not bring it back, so the dot is what is named.
        assertEquals(Seen.Hidden("$root/Work/.cache", Why.DOT), NoMedia.folder(chain("Work/.cache", "Work"), true))
    }

    @Test fun a_file_is_hidden_by_its_folder_or_its_own_dot() {
        assertEquals(Seen.Hidden("$root/Old", Why.MARKER), NoMedia.file(chain("Old/a", "Old"), "x.jpg", true))
        assertEquals(Seen.Shown(canHide = false), NoMedia.file(chain("Old/a"), "x.jpg", true))
        assertEquals(Seen.Hidden("$root/Old/a/.x.jpg", Why.DOT), NoMedia.file(chain("Old/a"), ".x.jpg", true))
        // In a standard folder with a marker the provider ignores, it is in the gallery.
        assertEquals(Seen.Shown(canHide = false), NoMedia.file(chain("Download", "Download"), "x.jpg", true))
    }

    @Test fun short_paths_read_from_the_top_of_the_volume() {
        assertEquals("Pictures/Old", NoMedia.shortPath("$root/Pictures/Old"))
        assertEquals("DCIM", NoMedia.shortPath("/storage/1A2B-3C4D/DCIM/"))
        assertEquals("/data/x", NoMedia.shortPath("/data/x"))
    }
}
