package dev.niccc2007.filet.locker

import dev.niccc2007.filet.home.MediaCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Locker's pages: what a kept page key means, and its files sorted into Home's categories. */
class LockerPagesTest {

    @Test fun a_page_survives_its_key_and_anything_unknown_is_the_home() {
        for (page in listOf(LockerPage.Home, LockerPage.All, LockerPage.New) + MediaCategory.entries.map { LockerPage.Category(it) }) {
            assertEquals(page, LockerPage.parse(page.key))
        }
        assertEquals(LockerPage.Home, LockerPage.parse(null))
        assertEquals(LockerPage.Home, LockerPage.parse("cat:holograms"))
        assertEquals(LockerPage.Home, LockerPage.parse("somewhere"))
    }

    @Test fun a_file_is_in_the_same_category_inside_the_locker_as_on_home() {
        assertEquals(MediaCategory.IMAGES, LockerCategory.of("passport.JPG"))
        assertEquals(MediaCategory.VIDEOS, LockerCategory.of("clip.mp4"))
        assertEquals(MediaCategory.AUDIO, LockerCategory.of("memo.m4a"))
        assertEquals(MediaCategory.DOCUMENTS, LockerCategory.of("contract.pdf"))
        assertEquals(MediaCategory.ARCHIVES, LockerCategory.of("old-phone.zip"))
        assertEquals(MediaCategory.APPS, LockerCategory.of("bank-backup.apk"))
        // None of the six: in All Content only.
        assertNull(LockerCategory.of("settings.json"))
        assertNull(LockerCategory.of("no-extension"))
    }

    @Test fun a_category_page_lists_its_own_files_newest_put_in_first_saying_where_from() {
        val files = listOf(
            LockerIndex.Entry("/a.jpg", dir = false, size = 10, mtime = 50, added = 100, origin = "local:///storage/emulated/0/Pictures/a.jpg"),
            LockerIndex.Entry("/Scans/b.jpg", dir = false, size = 20, mtime = 60, added = 300),
            LockerIndex.Entry("/c.pdf", dir = false, size = 30, added = 200),
            LockerIndex.Entry("/Scans", dir = true),
            // Kept before the time put in was: goes by its own time.
            LockerIndex.Entry("/d.png", dir = false, size = 5, mtime = 150),
        )
        val got = LockerCategory.entries(LockerPaths.MAIN, files, MediaCategory.IMAGES)
        assertEquals(listOf("b.jpg", "d.png", "a.jpg"), got.map { it.name })
        assertEquals(150L, got[1].added)
        assertEquals("from Pictures", got[2].origin)
        assertNull(got[0].origin)
        assertEquals(LockerFeed.node(LockerPaths.MAIN, files[0]).path.toString(), got[2].path)
    }

    @Test fun the_counts_are_named_for_their_kind() {
        assertEquals("photo", LockerCategory.noun(MediaCategory.IMAGES, 1))
        assertEquals("audio files", LockerCategory.noun(MediaCategory.AUDIO, 12))
        assertEquals("packages", LockerCategory.noun(MediaCategory.APPS, 0))
        assertTrue(LockerCategory.countLine(MediaCategory.IMAGES, 1, 10).startsWith("1 photo · "))
    }

    @Test fun all_content_counts_its_folders_only_when_it_has_some() {
        assertTrue(LockerCategory.allLine(214, 10, 3).endsWith(" · 3 folders"))
        assertTrue(LockerCategory.allLine(2, 10, 1).endsWith(" · 1 folder"))
        assertTrue(!LockerCategory.allLine(2, 10, 0).contains("folder"))
        assertTrue(LockerCategory.allLine(1, 10, 0).startsWith("1 file · "))
    }

    @Test fun new_in_the_locker_lists_every_file_by_when_it_went_in_saying_where_from() {
        val files = listOf(
            LockerIndex.Entry(path = "/Trips", dir = true),
            LockerIndex.Entry(path = "/Trips/a.jpg", dir = false, blob = "b", size = 10, mtime = 5, added = 50, origin = "/storage/emulated/0/DCIM/Camera/a.jpg"),
            LockerIndex.Entry(path = "/old.pdf", dir = false, blob = "c", size = 20, mtime = 7),
        )
        val rows = LockerNew.items(LockerPaths.MAIN, files)
        assertEquals(listOf("locker:///main/Trips/a.jpg", "locker:///main/old.pdf"), rows.map { it.node.path.toString() })
        // Put in at 50; a file kept before the time put in was recorded goes by its own time.
        assertEquals(listOf(50L, 7L), rows.map { it.arrived })
        assertEquals(listOf(5L, 7L), rows.map { it.at })
        assertEquals("from Camera", rows[0].origin)
    }

    @Test fun the_home_card_held_open_keeps_its_count_and_adds_the_time() {
        assertEquals(countLine(214, 5L) + " · 12:57 minutes left", heldLine(214 to 5L, "12:57 minutes left"))
        // Still being read: the time alone, rather than a count of nothing.
        assertEquals("45 seconds left", heldLine(null, "45 seconds left"))
    }
}
