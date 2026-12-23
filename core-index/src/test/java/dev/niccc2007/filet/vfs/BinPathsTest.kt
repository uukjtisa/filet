package dev.niccc2007.filet.vfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one "inside a bin" rule every list and the index read. See [BinPaths]. */
class BinPathsTest {

    @Test fun `the bin and everything in it, on a drive or in a Locker`() {
        assertTrue(BinPaths.inBin(VPath.of("local", "/storage/emulated/0/.filet-bin")))
        assertTrue(BinPaths.inBin(VPath.of("local", "/storage/emulated/0/.filet-bin/files/k1/a.jpg")))
        assertTrue(BinPaths.inBin("/storage/emulated/0/.filet-bin/info/k1"))
        assertTrue(BinPaths.inBin("locker:///main/.filet-bin/files/k2"))
        // A Locker's index holds paths from its own top.
        assertTrue(BinPaths.inBin("/.filet-bin/files/k2"))
        assertTrue(BinPaths.inBin(".filet-bin/info/k2"))
        assertTrue(BinPaths.inBin("D:\\Phone\\.filet-bin\\files\\k3"))
    }

    @Test fun `a name that only looks like the bin is not it`() {
        assertFalse(BinPaths.inBin(VPath.of("local", "/storage/emulated/0/DCIM/a.jpg")))
        // bin-old is not the bin
        assertFalse(BinPaths.inBin("/storage/emulated/0/.filet-bin-old/a.jpg"))
        assertFalse(BinPaths.inBin("/storage/emulated/0/my.filet-bin/a.jpg"))
        assertFalse(BinPaths.inBin("/x/filet-bin/a"))
        assertFalse(BinPaths.inBin(""))
    }

    @Test fun `the SQL pattern and the segment are the one folder name`() {
        assertEquals("%/.filet-bin/%", BinPaths.LIKE)
        assertEquals("/.filet-bin/", BinPaths.SEGMENT)
        assertTrue(BinPaths.isBin(BinPaths.DIR))
    }
}
