package dev.niccc2007.filet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RearrangementTest {

    private val start = Rearrangement(listOf("a", "b", "c", "d", "e", "f"))

    @Test
    fun `moving the last song to the top moves one song, not six`() {
        val a = start.move(5, 0)
        assertEquals(listOf("f", "a", "b", "c", "d", "e"), a.items)
        assertEquals(1, a.moved)
        assertTrue(a.changed)
        assertEquals(0, start.moved)
    }

    @Test
    fun `ticked songs go together, in their order, to a slot among the rest`() {
        val a = start.tick("e").tick("b")
        assertEquals(listOf("b", "e"), a.group)
        // Rest is a c d f; slot 3 is before f.
        assertEquals(listOf("a", "c", "d", "b", "e", "f"), a.moveGroup(a.ticked, 3).items)
        assertEquals(listOf("b", "e", "a", "c", "d", "f"), a.tickedToTop().items)
        assertEquals(listOf("a", "c", "d", "f", "b", "e"), a.tickedToBottom().items)
        // Unticking.
        assertEquals(setOf("e"), a.tick("b").ticked)
        assertTrue(a.untickAll().ticked.isEmpty())
    }

    @Test
    fun `reverse, sort, and undo one step at a time`() {
        val r = start.reversed()
        assertEquals(listOf("f", "e", "d", "c", "b", "a"), r.items)
        val lengths = mapOf("a" to 3, "b" to 1, "c" to null, "d" to 1, "e" to 2, "f" to 9)
        val s = r.sortedBy { lengths[it] }
        // Ties keep their present order (d before b), unknowns last.
        assertEquals(listOf("d", "b", "e", "a", "f", "c"), s.items)
        assertTrue(s.canUndo)
        assertEquals(r.items, s.undo().items)
        assertEquals(start.items, s.undo().undo().items)
        assertFalse(s.undo().undo().canUndo)
    }

    @Test
    fun `a change that changes nothing is not a step`() {
        assertFalse(start.move(2, 2).canUndo)
        assertFalse(start.moveGroup(emptyList(), 0).canUndo)
        assertFalse(start.sortedBy { it }.canUndo)
        // Out of range is a no-op, as a drag can end anywhere.
        assertEquals(start.items, start.move(9, 0).items)
    }

    @Test
    fun `a lifted song carries its group and puts it down where it lands`() {
        val items = listOf("a", "b", "c", "d", "e", "f")
        val group = listOf("b", "d", "e")
        // Lifting d: b and e leave their places, d stands for all three.
        val rows = Rearrangement.gathered(items, group, "d")
        assertEquals(listOf("a", "c", "d", "f"), rows)
        // Carried to the top, then put down: the group in its own order.
        val moved = listOf("d", "a", "c", "f")
        assertEquals(listOf("b", "d", "e", "a", "c", "f"), Rearrangement.spread(moved, group, "d"))
        // A group of one is just the row.
        assertEquals(items, Rearrangement.spread(items, listOf("c"), "c"))
    }

    @Test
    fun `a whole new order is one step, and only of the same songs`() {
        val next = listOf("b", "d", "a", "c", "e", "f")
        val a = start.arranged(next)
        assertEquals(next, a.items)
        assertTrue(a.canUndo)
        assertEquals(start.items, a.undo().items)
        assertEquals(start.items, start.arranged(listOf("a", "b")).items)
        assertEquals(start.items, start.arranged(listOf("a", "b", "c", "d", "e", "z")).items)
    }
}
