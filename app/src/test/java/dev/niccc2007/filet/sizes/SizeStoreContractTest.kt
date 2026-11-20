package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * The store's one promise: every folder's running totals equal a recount from scratch, after any
 * sequence of listings, refusals, removals and moves. See [SizeStore].
 */
class SizeStoreContractTest {

    private fun p(s: String) = VPath("local", s)
    private fun facts(bytes: Long, files: Int, folders: Int = 0, unsized: Int = 0) = DirFacts(bytes, files, folders, unsized)

    @Test fun `a listing adds its files to every folder above and its new folders as unread`() {
        val s = MemorySizeStore()
        s.put(p("/d"), facts(100, 2, 2), listOf("a", "b"), at = 1)
        val d = s.get(p("/d"))!!
        assertEquals(100, d.sub.bytes)
        assertEquals(2, d.sub.folders)
        assertEquals("both subfolders are still to be read", 2, d.sub.open)
        assertFalse(d.sub.complete)

        s.put(p("/d/a"), facts(50, 1), emptyList(), at = 2)
        s.put(p("/d/b"), facts(25, 5), emptyList(), at = 2)
        val after = s.get(p("/d"))!!.sub
        assertEquals(175, after.bytes)
        assertEquals(8, after.files)
        assertTrue(after.complete)
        assertEquals(listOf("a", "b"), s.children(p("/d")))
        assertTrue(s.drift().isEmpty())
    }

    @Test fun `a re-listing replaces only that folder, and a folder gone from it takes its subtree`() {
        val s = MemorySizeStore()
        s.put(p("/d"), facts(0, 0, 2), listOf("a", "b"), 1)
        s.put(p("/d/a"), facts(1000, 10, 1), listOf("deep"), 1)
        s.put(p("/d/a/deep"), facts(5000, 3), emptyList(), 1)
        s.put(p("/d/b"), facts(7, 1), emptyList(), 1)
        assertEquals(6007, s.get(p("/d"))!!.sub.bytes)

        s.put(p("/d/a"), facts(400, 4, 1), listOf("deep"), 2)
        assertEquals("deep was not read again and still counts", 5407, s.get(p("/d"))!!.sub.bytes)

        s.put(p("/d"), facts(0, 0, 1), listOf("b"), 3)
        assertEquals(7, s.get(p("/d"))!!.sub.bytes)
        assertNull(s.get(p("/d/a/deep")))
        assertTrue(s.drift().isEmpty())
    }

    @Test fun `a refused listing makes every total above it a floor, and a file with no size does too`() {
        val s = MemorySizeStore()
        s.put(p("/d"), facts(10, 1, 1), listOf("locked"), 1)
        s.block(p("/d/locked"), 1)
        val d = s.get(p("/d"))!!.sub
        assertEquals(1, d.blocked)
        assertEquals(0, d.open)
        assertFalse(d.complete)

        val t = MemorySizeStore()
        t.put(p("/e"), facts(10, 2, unsized = 1), emptyList(), 1)
        assertFalse(t.get(p("/e"))!!.sub.complete)
    }

    @Test fun `a folder recorded before its parent hangs from unread ancestors`() {
        val s = MemorySizeStore()
        s.put(p("/x/y/z"), facts(9, 1), emptyList(), 1)
        val x = s.get(p("/x"))!!
        assertEquals(DirState.UNLISTED, x.state)
        assertEquals(9, x.sub.bytes)
        assertEquals("x and y are unread", 2, x.sub.open)
        assertEquals(listOf(p("/x"), p("/x/y")), s.due(p("/x"), 10))
        assertTrue(s.drift().isEmpty())
    }

    @Test fun `a move carries the subtree, replaces what was there, and refuses to go inside itself`() {
        val s = MemorySizeStore()
        s.put(p("/a"), facts(0, 0, 1), listOf("m"), 1)
        s.put(p("/a/m"), facts(300, 3), emptyList(), 1)
        s.put(p("/b"), facts(0, 0, 1), listOf("m"), 1)
        s.put(p("/b/m"), facts(1, 1), emptyList(), 1)
        assertTrue(s.move(p("/a/m"), p("/b/m")))
        assertEquals(0, s.get(p("/a"))!!.sub.bytes)
        assertEquals(300, s.get(p("/b"))!!.sub.bytes)
        assertFalse(s.move(p("/b"), p("/b/m/inner")))
        assertTrue(s.drift().isEmpty())
    }

    @Test fun `a re-read keeps the figures, marks them last known, and each read clears its own mark`() {
        val s = MemorySizeStore()
        s.put(p("/d"), facts(10, 1, 1), listOf("a"), 1)
        s.put(p("/d/a"), facts(20, 1), emptyList(), 1)
        s.uncheck(p("/d"))
        val d = s.get(p("/d"))!!
        assertEquals(30, d.sub.bytes)
        assertEquals(2, d.sub.unchecked)
        assertFalse(d.checked)
        assertEquals(listOf(p("/d"), p("/d/a")), s.due(p("/d"), 10))
        s.put(p("/d/a"), facts(25, 1), emptyList(), 2)
        assertEquals(1, s.get(p("/d"))!!.sub.unchecked)
        assertEquals(listOf(p("/d")), s.due(p("/d"), 10))
        assertTrue(s.drift().isEmpty())
    }

    @Test fun `extensions and large files are summed over the subtree, largest first`() {
        val big = DirFacts.LARGE
        val s = MemorySizeStore()
        val top = DirFacts.of(listOf(DirFacts.Entry("a.mp4", false, 3 * big), DirFacts.Entry("x", true, 0)))
        val sub = DirFacts.of(listOf(DirFacts.Entry("b.mp4", false, 5 * big), DirFacts.Entry("c.jpg", false, 10)))
        s.put(p("/d"), top, listOf("x"), 1)
        s.put(p("/d/x"), sub, emptyList(), 1)
        val exts = s.exts(p("/d"))
        assertEquals(ExtTally(8 * big, 2), exts["mp4"])
        assertEquals(ExtTally(10, 1), exts["jpg"])
        assertEquals(listOf("b.mp4", "a.mp4"), s.large(p("/d"), "mp4", 10).map { it.second.name })
        assertEquals(p("/d/x"), s.large(p("/d"), null, 1).single().first)
    }

    @Test fun `after any sequence of changes, every subtree equals a recount from scratch`() {
        val names = listOf("a", "b", "c", "d")
        for (seed in 1..60) {
            val r = Random(seed)
            val s = MemorySizeStore()
            val known = mutableListOf(p("/r"))
            repeat(150) { step ->
                val at = known[r.nextInt(known.size)]
                when (r.nextInt(10)) {
                    in 0..5 -> {
                        val kids = names.filter { r.nextBoolean() }
                        s.put(at, facts(r.nextLong(0, 1_000), r.nextInt(0, 9), kids.size, unsized = if (r.nextInt(8) == 0) 1 else 0), kids, step.toLong())
                        for (k in kids) at.child(k).let { if (it !in known && it.segments.size < 7) known += it }
                    }
                    6 -> if (r.nextBoolean()) s.block(at, step.toLong()) else s.uncheck(at)
                    7 -> if (at != p("/r")) s.remove(at)
                    else -> {
                        val to = known[r.nextInt(known.size)].child(names[r.nextInt(names.size)])
                        if (to.segments.size < 7) {
                            s.move(at, to)
                            if (to !in known) known += to
                        }
                    }
                }
                val drift = s.drift()
                assertTrue("seed $seed step $step: $drift", drift.isEmpty())
            }
            // And the figure only claims to be whole when nothing beneath is unread or refused.
            val top = s.get(p("/r")) ?: continue
            if (top.sub.complete && top.sub.unchecked == 0L) assertTrue(s.due(p("/r"), 1).isEmpty())
        }
    }
}
