package dev.niccc2007.filet.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapFilterTest {

    private val now = 1_800_000_000_000L
    private val day = MapFilter.DAY
    private val here = "/storage/emulated/0/DCIM"

    @Test fun `a choice becomes the query, and the query reads back as the same choice`() {
        val c = MapFilterChoice(MapAge.YEAR, MapSize.MB_100, setOf(SizeKind.VIDEOS))
        val q = MapFilter.query(FileQuery(here), c, now)
        // a year is 365 days here. leap years can sue
        assertEquals(now - 365 * day, q.changedBefore)
        assertEquals(100L shl 20, q.atLeast)
        assertEquals(setOf(SizeKind.VIDEOS), q.kinds)
        assertEquals(c, MapFilter.choiceOf(q, now))
        // Opened a few days later, it is still "a year".
        assertEquals(MapAge.YEAR, MapFilter.choiceOf(q, now + 3 * day).age)
    }

    @Test fun `nothing chosen asks nothing, and Any clears each part`() {
        val q = MapFilter.query(FileQuery(here, atLeast = 5), MapFilterChoice(), now)
        assertTrue(q.everything)
        assertFalse(MapFilterChoice().on)
        assertEquals(MapFilterChoice(), MapFilter.choiceOf(FileQuery(here), now))
    }

    @Test fun `the folder, an extension and a hint's files are kept by a change, dropped by Clear`() {
        val base = FileQuery(here, ext = "mkv", only = setOf("$here/a.mkv"), label = "Big videos")
        val q = MapFilter.query(base, MapFilterChoice(size = MapSize.GB_1), now)
        assertEquals(here, q.under)
        assertEquals("mkv", q.ext)
        assertEquals(setOf("$here/a.mkv"), q.only)
        val cleared = MapFilter.cleared(q)
        assertNull(cleared.only)
        assertEquals("mkv", cleared.ext)
        assertEquals(0L, cleared.atLeast)
    }

    @Test fun `the words count files and bytes, and say when nothing narrows`() {
        assertEquals("No filter yet: everything shows.", MapFilter.status(FileCount(3, 10), 100, on = false))
        assertEquals("1 file match · 1.0 KB of the 2.0 KB here", MapFilter.status(FileCount(1, 1024), 2048, on = true))
        assertEquals("Show 1,204 files", MapFilter.showLabel(FileCount(1204, 1), on = true))
        assertEquals("Show everything", MapFilter.showLabel(FileCount(0, 0), on = false))
        assertEquals("1.0 MB of 2.0 MB match · 12 files", MapFilter.matchLine(FileCount(12, 1L shl 20), 2L shl 20))
        assertEquals("1 matching file inside", MapFilter.rowMeta(1, isDir = true))
        assertEquals("matches", MapFilter.rowMeta(1, isDir = false))
    }

    @Test fun `the bar is the share matched, never a hairline that reads as nothing`() {
        assertEquals(1f, MapFilter.share(FileCount(0, 0), 100, on = false))
        assertEquals(0.01f, MapFilter.share(FileCount(1, 1), 1_000_000, on = true))
        assertEquals(0.5f, MapFilter.share(FileCount(1, 50), 100, on = true))
        assertEquals(0f, MapFilter.share(FileCount(0, 0), 100, on = true))
    }

    @Test fun `the strip gets one chip per part, and each drops only its own`() {
        val q = FileQuery(
            here, changedBefore = now - 182 * day, atLeast = 10L shl 20,
            kinds = setOf(SizeKind.PICTURES, SizeKind.VIDEOS), only = setOf("x"), label = "Thumbnail caches",
        )
        val parts = MapFilter.parts(q, now)
        assertEquals(
            listOf("Thumbnail caches", "Not changed for 6 months", "Over 10 MB", "Videos, Pictures"),
            parts.map { it.label },
        )
        val noSize = MapFilter.drop(q, MapFilter.PartKey.SIZE)
        assertEquals(0L, noSize.atLeast)
        assertEquals(q.changedBefore, noSize.changedBefore)
        val noHint = MapFilter.drop(q, MapFilter.PartKey.ONLY)
        assertNull(noHint.only)
        assertNull(noHint.label)
        assertEquals(q.kinds, noHint.kinds)
        assertTrue(MapFilter.parts(FileQuery(here), now).isEmpty())
    }
}
