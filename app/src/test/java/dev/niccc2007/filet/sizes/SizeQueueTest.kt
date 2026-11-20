package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.Sizing
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order, the pace and the policy of the size engine. See [SizeQueue], [SizePace], [SizePolicy]. */
class SizeQueueTest {

    private fun p(s: String) = VPath("local", s)
    private val all = SizeClass.entries.toSet()

    /** Each root has [n] folders due, named root/1..n. */
    private class Frontier(n: Int, roots: List<VPath>) {
        val left = roots.associateWith { r -> ArrayDeque((1..n).map { r.child("$it") }) }.toMutableMap()
        fun due(root: VPath): VPath? = left[root]?.firstOrNull()
        fun read(dir: VPath) { left.values.forEach { it.remove(dir) } }
    }

    @Test fun `visible rows take turns, newest demand first, one folder each`() {
        val q = SizeQueue()
        val rows = listOf(p("/a"), p("/b"), p("/c"))
        q.demand(SizeClass.VISIBLE, rows)
        val f = Frontier(2, rows)
        val order = generateSequence { q.next(all, f::due)?.also { f.read(it.dir) } }.map { it.dir.path }.toList()
        assertEquals(listOf("/a/1", "/b/1", "/c/1", "/a/2", "/b/2", "/c/2"), order)
    }

    @Test fun `a measure by hand comes before rows, rows before the sweep, and a disallowed class waits`() {
        val q = SizeQueue()
        q.want(p("/drive"), SizeClass.SWEEP)
        q.demand(SizeClass.VISIBLE, listOf(p("/row")))
        q.want(p("/hand"), SizeClass.EXPLICIT)
        val f = Frontier(1, listOf(p("/drive"), p("/row"), p("/hand")))
        assertEquals(p("/hand/1"), q.next(all, f::due)!!.dir.also(f::read))
        assertEquals(p("/row/1"), q.next(all, f::due)!!.dir.also(f::read))
        assertNull("the sweep is not allowed", q.next(setOf(SizeClass.EXPLICIT, SizeClass.VISIBLE), f::due))
        assertEquals(p("/drive/1"), q.next(all, f::due)!!.dir)
    }

    @Test fun `a row scrolled away is withdrawn, a finished root is dropped unless still being read`() {
        val q = SizeQueue()
        q.demand(SizeClass.VISIBLE, listOf(p("/a"), p("/b")))
        q.demand(SizeClass.VISIBLE, listOf(p("/b")))
        assertNull(q.classOf(p("/a")))
        assertNull(q.next(all, { null }, busy = { true }))
        assertEquals(SizeClass.VISIBLE, q.classOf(p("/b")))
        q.next(all, { null })
        assertNull(q.classOf(p("/b")))
    }

    @Test fun `a root keeps the highest class it was asked for`() {
        val q = SizeQueue()
        q.want(p("/a"), SizeClass.EXPLICIT)
        q.demand(SizeClass.VISIBLE, listOf(p("/a")))
        assertEquals(SizeClass.EXPLICIT, q.classOf(p("/a")))
        q.demand(SizeClass.VISIBLE, emptyList())
        assertEquals("withdrawing rows does not stop a measure by hand", SizeClass.EXPLICIT, q.classOf(p("/a")))
        assertEquals(SizeClass.EXPLICIT, q.covering(p("/a/deep")))
    }

    // ── pace ──

    @Test fun `a list in motion holds every reader, and off screen only a measure by hand runs`() {
        assertEquals(SizePace.HELD, SizePace.of(SizePace.Conditions(started = true, scrolling = true)))
        assertEquals(SizePace.HELD, SizePace.of(SizePace.Conditions(started = true, listing = true)))
        assertEquals(setOf(SizeClass.EXPLICIT), SizePace.of(SizePace.Conditions(started = false)).allowed)
    }

    @Test fun `heat, battery saver and a low battery cut the work in steps`() {
        val normal = SizePace.of(SizePace.Conditions(started = true, thermal = Thermal.NONE, battery = 80))
        assertEquals(2, normal.workers)
        assertEquals(all, normal.allowed)
        val saver = SizePace.of(SizePace.Conditions(started = true, powerSave = true))
        assertEquals(setOf(SizeClass.EXPLICIT, SizeClass.VISIBLE), saver.allowed)
        assertEquals(1, saver.workers)
        val low = SizePace.of(SizePace.Conditions(started = true, battery = 15))
        assertEquals(saver.allowed, low.allowed)
        assertEquals("charging lifts the low-battery stop", all, SizePace.of(SizePace.Conditions(started = true, battery = 15, charging = true)).allowed)
        val warm = SizePace.of(SizePace.Conditions(started = true, thermal = Thermal.MODERATE))
        assertEquals(0.25f, warm.urgentDuty)
        for (t in listOf(Thermal.SEVERE, Thermal.CRITICAL, Thermal.EMERGENCY, Thermal.SHUTDOWN)) {
            assertEquals(setOf(SizeClass.EXPLICIT), SizePace.of(SizePace.Conditions(started = true, thermal = t)).allowed)
        }
    }

    @Test fun `a reader at a fifth of the time rests four times what it read`() {
        assertEquals(400L, SizePace.restMs(100, 0.2f))
        assertEquals(0L, SizePace.restMs(100, 1f))
        assertEquals(0L, SizePace.restMs(0, 0.2f))
    }

    // ── policy ──

    @Test fun `remote folders are measured only by hand, and Locker names never reach the disk`() {
        assertEquals(setOf(SizeClass.EXPLICIT), SizePolicy.of(Sizing.REMOTE).unasked)
        assertFalse(SizePolicy.of(Sizing.PRIVATE).persisted)
        assertFalse(SizePolicy.of(Sizing.CONTAINER).persisted)
        assertTrue(SizePolicy.of(Sizing.LOCAL).persisted)
        assertTrue(SizeClass.SWEEP in SizePolicy.of(Sizing.LOCAL).unasked)
        assertFalse(SizeClass.SWEEP in SizePolicy.of(Sizing.TREE).unasked)
        for (s in Sizing.entries) assertTrue("$s allows a measure by hand", SizeClass.EXPLICIT in SizePolicy.of(s).unasked)
    }
}
