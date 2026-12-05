package dev.niccc2007.filet.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiskTypeListTest {

    private val gb = 1L shl 30
    private val mb = 1L shl 20
    private val top = "local:///storage/emulated/0"

    @Test fun `kinds are largest first with Everything else last, and empty rows are dropped`() {
        val groups = DiskTypePlan.groups(
            listOf(
                ExtTally("bin", SizeKind.OTHER, 40, 11 * gb),
                ExtTally("jpg", SizeKind.PICTURES, 7410, 9 * gb),
                ExtTally("mkv", SizeKind.VIDEOS, 14, 8 * gb),
                ExtTally("mp4", SizeKind.VIDEOS, 411, 12 * gb),
                ExtTally("png", SizeKind.PICTURES, 1980, 1 * gb),
                ExtTally("txt", SizeKind.DOCUMENTS, 3, 0),
            ),
        )
        assertEquals(listOf(SizeKind.VIDEOS, SizeKind.PICTURES, SizeKind.OTHER), groups.map { it.kind })
        assertEquals(listOf("mp4", "mkv"), groups[0].exts.map { it.ext })
        assertEquals(425, groups[0].files)
        assertEquals(20 * gb, groups[0].bytes)
        assertEquals(41 * gb, DiskTypePlan.total(groups))
    }

    @Test fun `the query keeps the filter's parts here and leaves out zero-byte files`() {
        val filter = FileQuery(under = top, atLeast = 10 * mb, kinds = setOf(SizeKind.VIDEOS))
        val q = DiskTypePlan.query("$top/Movies", filter)
        assertEquals("$top/Movies", q.under)
        assertEquals(10 * mb, q.atLeast)
        assertEquals(setOf(SizeKind.VIDEOS), q.kinds)
        assertEquals(FileQuery(under = top, atLeast = 1), DiskTypePlan.query(top, null))
    }

    @Test fun `an open extension lists a few, then says how many more`() {
        assertEquals(11, DiskTypePlan.more(14, DiskTypePlan.FIRST))
        assertEquals(0, DiskTypePlan.more(2, 2))
        assertEquals(28, DiskTypePlan.next(3))
        assertEquals("11 more, largest first", DiskTypeWords.more(11))
        assertEquals("7,407 more, largest first", DiskTypeWords.more(7407))
    }

    @Test fun `pick all words name the count, the extension and the size`() {
        assertEquals("Pick all 14 .mkv files · 8.1 GB", DiskTypeWords.pickAll(14, "mkv", (8.1 * gb).toLong()))
        assertEquals("Pick the 1 .iso file · 4.0 GB", DiskTypeWords.pickAll(1, "iso", 4 * gb))
        assertEquals("Pick all 7,410 .jpg files · 8.9 GB", DiskTypeWords.pickAll(7410, "jpg", (8.9 * gb).toLong()))
        assertEquals("Pick all 3 files with no extension · 2.0 MB", DiskTypeWords.pickAll(3, "", 2 * mb))
        assertEquals(".mkv", DiskTypeWords.ext("mkv"))
        assertEquals("No extension", DiskTypeWords.ext(""))
        assertEquals("1 file", DiskTypeWords.files(1))
        assertEquals("1,210 files", DiskTypeWords.files(1210))
    }

    @Test fun `the add takes the picks, or every file while none is picked`() {
        val every = listOf("a", "b", "c", "d")
        val none = ExtPicks()
        assertTrue(none.needsEvery)
        assertEquals(every, none.taking(every))
        assertEquals("Add all to basket", DiskTypeWords.add(none.count(4), 4))

        val two = none.flip("c").flip("a")
        assertFalse(two.needsEvery)
        assertEquals(listOf("a", "c"), two.taking(emptyList()))
        assertEquals("Add 2 to basket", DiskTypeWords.add(two.count(4), 4))
        assertTrue(two.has("a") && !two.has("b"))

        val all = two.pickAll(4)
        assertTrue(all.every(4))
        assertEquals("Add all to basket", DiskTypeWords.add(all.count(4), 4))
        val allButB = all.flip("b")
        assertFalse(allButB.every(4))
        assertEquals(3, allButB.count(4))
        assertEquals(listOf("a", "c", "d"), allButB.taking(every))
        // Pick all again from a partial pick takes every one; from every one it clears.
        assertTrue(allButB.pickAll(4).every(4))
        assertEquals(ExtPicks(), all.pickAll(4))
    }

    @Test fun `a file's place is said from here`() {
        assertEquals("Movies/trailers", DiskTypeWords.where("$top/Movies/trailers", top))
        assertEquals("Here", DiskTypeWords.where("$top/", top))
        assertEquals("trailers", DiskTypeWords.where("$top/Movies/trailers", "$top/Movies/"))
        assertEquals("VID", DiskTypeWords.glyph(SizeKind.VIDEOS))
        assertEquals("% OF DOWNLOAD", DiskTypeWords.ofHead("Download"))
    }
}
