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

    @Test fun new_is_every_file_the_last_put_in_first_however_old() {
        val files = listOf(
            file("/old.jpg", now - 90 * day),
            file("/yesterday.mp4", now - day),
            file("/today.jpg", now - 60_000),
        )
        assertEquals(listOf("/today.jpg", "/yesterday.mp4", "/old.jpg"), LockerFeed.newest(files).map { it.path })
    }

    @Test fun a_file_never_stamped_goes_by_its_own_time_and_folders_never_show() {
        val unstamped = file("/never-stamped.txt", 0).copy(mtime = now - 2 * day)
        val files = listOf(
            file("/a-week-ago.pdf", now - 7 * day),
            unstamped,
            file("/today.jpg", now - 60_000),
            LockerIndex.Entry("/Folder", dir = true, added = now),
        )
        assertEquals(listOf("/today.jpg", "/never-stamped.txt", "/a-week-ago.pdf"), LockerFeed.newest(files).map { it.path })
        assertEquals(now - 2 * day, LockerFeed.putIn(unstamped))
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
        val n = LockerFeed.node(LockerPaths.MAIN, file("/Scans/id.jpg", 1))
        assertEquals(LockerPaths.SCHEME, n.path.scheme)
        assertEquals(LockerPaths.of(LockerPaths.MAIN, "/Scans/id.jpg"), n.path)
        assertEquals("/Scans/id.jpg", LockerPaths.relOf(n.path))
        assertEquals(10L, n.size)
    }
}
