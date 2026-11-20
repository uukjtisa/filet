package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One listing's facts, and the loop rule beside them. See [DirFacts] and [LoopRule]. */
class DirFactsTest {

    private fun f(name: String, size: Long, inode: Long = 0, mtime: Long = 0) = DirFacts.Entry(name, false, size, mtime, inode)

    @Test fun `direct files are summed, folders counted, and a file with no size marked`() {
        val facts = DirFacts.of(listOf(f("a.jpg", 10), f("b.JPG", 20), DirFacts.Entry("sub", true, 4096), f("c", -1)))
        assertEquals(30, facts.bytes)
        assertEquals(3, facts.files)
        assertEquals(1, facts.folders)
        assertEquals(1, facts.unsized)
        assertEquals(ExtTally(30, 2), facts.exts["jpg"])
        assertEquals("no extension goes to the other bucket", ExtTally(0, 1), facts.exts[DirFacts.OTHER])
    }

    @Test fun `a hard link listed twice counts once, and different files of one size do not collapse`() {
        val facts = DirFacts.of(listOf(f("a", 100, inode = 7, mtime = 1), f("a-link", 100, inode = 7, mtime = 1), f("b", 100, inode = 8, mtime = 1)))
        assertEquals(200, facts.bytes)
        assertEquals(2, facts.files)
    }

    @Test fun `only files of 1 MiB or more go to the large table, largest first`() {
        val m = DirFacts.LARGE
        val facts = DirFacts.of(listOf(f("small.bin", m - 1), f("one.mkv", m), f("three.mkv", 3 * m)))
        assertEquals(listOf("three.mkv", "one.mkv"), facts.large.map { it.name })
        assertEquals("mkv", facts.large.first().ext)
    }

    @Test fun `past the cap the smallest extensions fold into other, and nothing is lost`() {
        val entries = (1..40).map { f("x.e$it", it.toLong() * 100) }
        val facts = DirFacts.of(entries)
        assertTrue(facts.exts.size <= DirFacts.EXT_CAP)
        assertEquals(entries.sumOf { it.size }, facts.exts.values.sumOf { it.bytes })
        assertEquals(40, facts.exts.values.sumOf { it.count })
        assertTrue("the largest is kept by name", "e40" in facts.exts)
        assertFalse("the smallest is folded", "e1" in facts.exts)
    }

    @Test fun `a folder whose inode is already on the way down is not descended into`() {
        assertTrue(LoopRule.descends(5, listOf(1, 2, 3), depth = 3))
        assertFalse(LoopRule.descends(2, listOf(1, 2, 3), depth = 3))
        assertTrue("no inode, no cycle through Filet", LoopRule.descends(0, listOf(0, 0), depth = 3))
        assertFalse(LoopRule.descends(0, emptyList(), depth = LoopRule.MAX_DEPTH + 1))
    }

    @Test fun `a folder cannot move inside itself or across backends`() {
        val a = VPath("local", "/a")
        assertTrue(LoopRule.canMove(a, VPath("local", "/b/a")))
        assertTrue(LoopRule.canMove(a, a))
        assertFalse(LoopRule.canMove(a, VPath("local", "/a/inner")))
        assertFalse(LoopRule.canMove(a, VPath("smb", "/a")))
        assertTrue("a sibling sharing the prefix is not inside", LoopRule.canMove(a, VPath("local", "/ab")))
    }
}
