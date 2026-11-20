package dev.niccc2007.filet.locker

import dev.niccc2007.filet.locker.LockerFeed.Shelf
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

/** The Locker Home's categories and its new files, from the index alone. */
class LockerFeedTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 100 * day

    private fun file(path: String, added: Long) = LockerIndex.Entry(path = path, dir = false, blob = "b", size = 10, added = added)

    @Test fun each_file_has_one_shelf_by_the_type_table() {
        assertEquals(Shelf.PICTURES, LockerFeed.shelfOf("passport.JPG"))
        assertEquals(Shelf.VIDEOS, LockerFeed.shelfOf("clip.mp4"))
        assertEquals(Shelf.AUDIO, LockerFeed.shelfOf("memo.m4a"))
        assertEquals(Shelf.DOCUMENTS, LockerFeed.shelfOf("contract.pdf"))
        assertEquals(Shelf.OTHER, LockerFeed.shelfOf("bank.apk"))
        assertEquals(Shelf.OTHER, LockerFeed.shelfOf("backup.zip"))
        assertEquals(Shelf.OTHER, LockerFeed.shelfOf("no-extension"))
    }

    @Test fun shelves_keep_their_order_and_leave_out_the_empty_ones() {
        val files = listOf(
            file("/a.pdf", 1), file("/b.jpg", 5), file("/c.jpg", 9), file("/d.jpg", 2),
            file("/e.jpg", 7), file("/f.jpg", 3), LockerIndex.Entry(path = "/Scans", dir = true),
        )
        val got = LockerFeed.shelves(files)
        assertEquals(listOf(Shelf.PICTURES, Shelf.DOCUMENTS), got.map { it.shelf })
        assertEquals(5, got[0].count)
        // The cover is the newest four.
        assertEquals(listOf("/c.jpg", "/e.jpg", "/b.jpg", "/f.jpg"), got[0].newest.map { it.path })
    }

    @Test fun new_means_added_in_the_last_week_newest_first() {
        val files = listOf(
            file("/old.jpg", now - 8 * day),
            file("/yesterday.mp4", now - day),
            file("/today.jpg", now - 60_000),
            file("/never-stamped.txt", 0),
        )
        assertEquals(listOf("/today.jpg", "/yesterday.mp4"), LockerFeed.added(files, now).map { it.path })
    }

    @Test fun a_shelf_opens_on_its_files_newest_first() {
        val files = listOf(file("/a.mp4", 1), file("/b.jpg", 3), file("/c.mp4", 2))
        assertEquals(listOf("/c.mp4", "/a.mp4"), LockerFeed.of(Shelf.VIDEOS, files).map { it.path })
    }

    @Test fun the_tries_line_counts_them_and_says_each_day_once() {
        val utc = TimeZone.getTimeZone("UTC")
        val hour = 3_600_000L
        val at = now + 9 * hour
        val t1 = now + 8 * hour + 41 * 60_000
        val t2 = now + 8 * hour + 42 * 60_000
        assertEquals("1 wrong try since it was last opened · today 08:41", LockerFeed.triesLine(listOf(t1), at, utc))
        assertEquals(
            "3 wrong tries since it was last opened · today 08:41, 08:42, 08:42",
            LockerFeed.triesLine(listOf(t1, t2, t2), at, utc),
        )
        val lateLastNight = now - hour + 10 * 60_000
        assertEquals(
            "2 wrong tries since it was last opened · yesterday 23:10, today 08:41",
            LockerFeed.triesLine(listOf(lateLastNight, t1), at, utc),
        )
        // Past the few it names, the rest are counted and marked as left out.
        val six = List(6) { t1 + it * 60_000L }
        assertEquals(
            "6 wrong tries since it was last opened · …, today 08:43, 08:44, 08:45, 08:46",
            LockerFeed.triesLine(six, at, utc),
        )
    }

    @Test fun a_span_reads_largest_part_first() {
        assertEquals("30 minutes", LockerFeed.spanWords(30 * 60_000L))
        assertEquals("1 hour 30 minutes", LockerFeed.spanWords(90 * 60_000L))
        assertEquals("2 hours", LockerFeed.spanWords(2 * 3_600_000L))
        assertEquals("1 minute 1 second", LockerFeed.spanWords(61_000L))
        assertEquals("45 seconds", LockerFeed.spanWords(45_999L))
        assertEquals("0 seconds", LockerFeed.spanWords(0L))
    }

    @Test fun its_node_is_the_one_the_drive_lists() {
        val n = LockerFeed.node(file("/Scans/id.jpg", 1))
        assertEquals(LockerPaths.SCHEME, n.path.scheme)
        assertEquals("/Scans/id.jpg", n.path.path)
        assertEquals(10L, n.size)
    }
}
