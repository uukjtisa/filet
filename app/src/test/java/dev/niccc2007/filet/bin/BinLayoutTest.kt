package dev.niccc2007.filet.bin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading a bin's layout from a path, and which of its things are old. */
class BinLayoutTest {

    private val day = BinRules.DAY
    private val now = 1_800_000_000_000L
    private val top = "local:///storage/emulated/0"

    @Test fun `a path in a bin names its top and its thing`() {
        assertEquals(top, Bins.binTopOf("$top/.filet-bin/files/k1/DCIM/a.jpg"))
        assertEquals("k1", Bins.itemIdOf("$top/.filet-bin/files/k1/DCIM/a.jpg"))
        assertEquals("k2", Bins.itemIdOf("locker:///main/.filet-bin/files/k2"))
        assertEquals("locker:///main", Bins.binTopOf("locker:///main/.filet-bin/files/k2"))
    }

    @Test fun `records, the bin's own folders and paths outside a bin are no thing`() {
        assertNull(Bins.itemIdOf("$top/.filet-bin/info/k1"))
        assertNull(Bins.itemIdOf("$top/.filet-bin/files"))
        assertNull(Bins.itemIdOf("$top/.filet-bin/files/"))
        assertNull(Bins.itemIdOf("$top/DCIM/files/k1"))
        assertNull(Bins.binTopOf("$top/DCIM/a.jpg"))
    }

    @Test fun `old is past half the keep time, and nothing is old kept for ever`() {
        fun deleted(ago: Long) = BinItem("k", top, "$top/a", now - ago, 1, isDir = false)
        assertFalse(BinRules.old(deleted(14 * day), 30, now))
        assertTrue(BinRules.old(deleted(15 * day), 30, now))
        assertTrue(BinRules.old(deleted(4 * day), 7, now))
        assertFalse(BinRules.old(deleted(400 * day), BinRules.KEEP_FOREVER, now))
    }
}
