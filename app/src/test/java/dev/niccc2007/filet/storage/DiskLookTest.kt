package dev.niccc2007.filet.storage

import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The approved storage mock's rules for the strip, the header and the tree's focus, round 3. */
class DiskLookTest {
    private val gb = 1_000_000_000L

    @Test fun `the drive bar adds up to the drive`() {
        // 128 GB, 51.6 GB free, the walk has measured 61.3 GB of which this folder is 30 GB.
        val p = DriveParts.of(StripFigures(30 * gb, true, 0, 61_300_000_000L), 128 * gb, 51_600_000_000L)!!
        assertEquals(30 * gb, p.here)
        assertEquals(31_300_000_000L, p.other)
        // Apps & system: what is used less everything Filet could measure.
        assertEquals(15_100_000_000L, p.unread)
        assertEquals(p.total, p.here + p.other + p.unread + p.free)
    }

    @Test fun `a walk that has read more than the drive says is used is not drawn past it`() {
        val p = DriveParts.of(StripFigures(90 * gb, false, 0, 120 * gb), 100 * gb, 20 * gb)!!
        assertEquals(80 * gb, p.here)
        assertEquals(0L, p.other)
        assertEquals(0L, p.unread)
        assertEquals(p.total, p.here + p.other + p.unread + p.free)
    }

    @Test fun `no bar without the drive's size`() {
        assertNull(DriveParts.of(StripFigures(1, true, 0, 1), null, null))
        assertNull(DriveParts.of(StripFigures(1, true, 0, 1), 0, 0))
    }

    @Test fun `a header key sorts by it, and tapped again turns round`() {
        val byName = SortSpec(key = SortKey.NAME, descending = true)
        val bySize = DiskSort.tapped(byName, SortKey.SIZE)
        assertEquals(SortKey.SIZE, bySize.key)
        assertTrue("largest first on the first tap", bySize.descending)
        assertFalse(DiskSort.tapped(bySize, SortKey.SIZE).descending)
        // What the header does not name is kept.
        assertEquals(byName.foldersFirst, bySize.foldersFirst)
    }

    @Test fun `only the focused branch keeps its figures`() {
        val movies = VPath.parse("file:///storage/emulated/0/Download/Movies")
        val inside = VPath.parse("file:///storage/emulated/0/Download/Movies/2025")
        val beside = VPath.parse("file:///storage/emulated/0/Download/Telegram")
        assertTrue(DiskFocus.inBranch(movies, movies))
        assertTrue(DiskFocus.inBranch(movies, inside))
        assertFalse(DiskFocus.inBranch(movies, beside))
        // Nothing focused: every row is the folder's.
        assertTrue(DiskFocus.inBranch(null, beside))
    }

    @Test fun `a stored choice that is gone falls back to the default`() {
        assertEquals(DiskShow.LIT, DiskShow.of(null))
        assertEquals(DiskShow.LIT, DiskShow.of("GRADIENT"))
        assertEquals(DiskShow.BAR, DiskShow.of("BAR"))
        assertEquals(DiskLayout.LIST, DiskLayout.of("x"))
        assertEquals(DiskLayout.GRID, DiskLayout.of("GRID"))
    }
}
