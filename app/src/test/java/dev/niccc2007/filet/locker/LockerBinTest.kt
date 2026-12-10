package dev.niccc2007.filet.locker

import dev.niccc2007.filet.home.MediaCategory
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What a Locker deletes stays out of its lists: the bin is a folder inside the Locker, and its
 * New card, New page, categories and counts all leave it out, so none says more than it lists.
 */
class LockerBinTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 100 * day

    private fun file(path: String, added: Long = now, size: Long = 10) =
        LockerIndex.Entry(path = path, dir = false, blob = "b", size = size, added = added)

    private fun folder(path: String) = LockerIndex.Entry(path = path, dir = true)

    /** A Locker with two kept files and one deleted: the deleted one, its record and the bin's folders. */
    private val files = listOf(
        file("/kept.jpg", now - day, size = 100),
        file("/Docs/kept.pdf", now - 2 * day, size = 200),
        file("/.filet-bin/files/k1", now, size = 5_000),
        file("/.filet-bin/info/k1", now, size = 90),
    )

    private fun index(): LockerIndex {
        val i = LockerIndex()
        for (f in listOf(folder("/Docs"), folder("/.filet-bin"), folder("/.filet-bin/files"), folder("/.filet-bin/info"))) i.put(f)
        for (f in files) i.put(f)
        return i
    }

    @Test fun `the new card leaves a deleted file out, and its record`() {
        assertEquals(listOf("/kept.jpg", "/Docs/kept.pdf"), LockerFeed.newest(files).map { it.path })
    }

    @Test fun `the new page agrees with the card`() {
        val rows = LockerNew.items(LockerPaths.MAIN, files)
        assertEquals(setOf("kept.jpg", "kept.pdf"), rows.map { it.node.name }.toSet())
    }

    @Test fun `a category page leaves the bin out`() {
        val deletedPicture = file("/.filet-bin/files/holiday.jpg", now)
        val rows = LockerCategory.entries(LockerPaths.MAIN, files + deletedPicture, MediaCategory.IMAGES)
        assertEquals(listOf("kept.jpg"), rows.map { it.name })
    }

    @Test fun `the counts are what the pages list, and the bin's space is not in them`() {
        val i = index()
        assertEquals(LockerIndex.Shown(files = 2, bytes = 300, folders = 1), i.shownTotals())
        assertEquals(listOf("/Docs/kept.pdf", "/kept.jpg"), i.shown().map { it.path }.sorted())
        // Every file is still known to the index: the sealed files on disk are checked against it.
        assertEquals(4, i.files().size)
    }
}
