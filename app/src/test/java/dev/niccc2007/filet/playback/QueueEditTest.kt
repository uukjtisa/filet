package dev.niccc2007.filet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueEditTest {

    private val list = listOf("a", "b", "c", "d", "e")

    private fun apply(list: List<String>, queue: List<String>, takeOut: Set<String> = emptySet(), add: List<String> = emptyList()) =
        QueueEdit.applied(list, queue, takeOut, add)

    @Test
    fun `an untouched queue is no change`() {
        val p = QueueEdit.plan(list, list, list)
        assertFalse(p.any)
        assertFalse(p.asks)
    }

    @Test
    fun `a moved song is a reorder that applies without asking`() {
        val q = listOf("a", "d", "b", "c", "e")
        val p = QueueEdit.plan(list, list, q)
        assertTrue(p.reordered)
        assertFalse(p.asks)
        assertEquals(q, apply(list, q))
    }

    @Test
    fun `a song taken out of the queue stays in its place unless taken out on purpose`() {
        // b swiped away, d pulled forward.
        val q = listOf("a", "d", "c", "e")
        val p = QueueEdit.plan(list, list, q)
        assertEquals(listOf("b"), p.takenOut)
        assertTrue(p.asks)
        assertEquals(listOf("a", "b", "d", "c", "e"), apply(list, q))
        assertEquals(listOf("a", "d", "c", "e"), apply(list, q, takeOut = setOf("b")))
    }

    @Test
    fun `a missing file that never reached the queue is not taken out and keeps its place`() {
        // c's file is gone, so the queue started without it; then d was pulled ahead of b.
        val baseline = listOf("a", "b", "d", "e")
        val q = listOf("a", "d", "b", "e")
        val p = QueueEdit.plan(list, baseline, q)
        assertTrue(p.takenOut.isEmpty())
        assertFalse(p.asks)
        assertEquals(listOf("a", "d", "c", "b", "e"), apply(list, q))
        // b swiped away as well: only b counts as taken out.
        assertEquals(listOf("b"), QueueEdit.plan(list, baseline, listOf("a", "d", "e")).takenOut)
        assertEquals(listOf("a", "c", "d", "e"), apply(list, listOf("a", "d", "e"), takeOut = setOf("b")))
    }

    @Test
    fun `an added song joins after the queue's song before it, only when asked`() {
        val q = listOf("a", "x", "b", "c", "d", "e", "y")
        val p = QueueEdit.plan(list, list, q)
        assertEquals(listOf("x", "y"), p.added)
        assertFalse(p.reordered)
        assertEquals(list, apply(list, q))
        assertEquals(q, apply(list, q, add = p.added))
        // Added at the very front goes first.
        assertEquals(listOf("z") + list, apply(list, listOf("z") + list, add = listOf("z")))
        // A song a playlist may not hold is never offered.
        assertEquals(listOf("y"), QueueEdit.plan(list, list, q, keeps = { it != "x" }).added)
    }

    @Test
    fun `all three at once`() {
        // c out, e to the front, x added after a.
        val q = listOf("e", "a", "x", "b", "d")
        val p = QueueEdit.plan(list, list, q)
        assertEquals(listOf("e", "a", "x", "b", "d"), apply(list, q, takeOut = p.takenOut.toSet(), add = p.added))
        // Kept, c holds the third place it had; the songs in both fill the other places in the queue's order.
        assertEquals(listOf("e", "a", "c", "b", "d"), apply(list, q))
    }

    @Test
    fun `the chips show while the queue differs from how it started, unless put away as it is`() {
        val q = listOf("a", "c", "b")
        assertFalse(QueueEdit.offered(list, list, null))
        assertTrue(QueueEdit.offered(q, list, null))
        assertFalse(QueueEdit.offered(q, list, q))
        // Changed again after being put away: back.
        assertTrue(QueueEdit.offered(listOf("c", "a", "b"), list, q))
        // Moved back to how it started: gone.
        assertFalse(QueueEdit.offered(list, list, q))
    }

    @Test
    fun `the playing song keeps playing when a song moves past it`() {
        // Playing index 2.
        assertEquals(2, QueueEdit.indexAfterMove(2, 0, 1))
        assertEquals(1, QueueEdit.indexAfterMove(2, 0, 2))
        assertEquals(1, QueueEdit.indexAfterMove(2, 1, 4))
        assertEquals(3, QueueEdit.indexAfterMove(2, 4, 2))
        assertEquals(3, QueueEdit.indexAfterMove(2, 3, 0))
        assertEquals(2, QueueEdit.indexAfterMove(2, 4, 3))
        // The playing song itself moved.
        assertEquals(0, QueueEdit.indexAfterMove(2, 2, 0))
        assertEquals(4, QueueEdit.indexAfterMove(2, 2, 4))
    }
}
