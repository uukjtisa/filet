package dev.niccc2007.filet.ui

import dev.niccc2007.filet.ui.Fingers.Finger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FingersTest {
    private fun f(id: Long, x: Float, y: Float = 0f) = Finger(id, x, y)

    /** Goes through [steps] and says how large a page of 1 is after them. */
    private fun Fingers.size(vararg steps: List<Finger>): Float = steps.fold(1f) { s, at -> s * move(at).ratio }

    @Test fun `two fingers stretch by how far they part, and closing them undoes it`() {
        val two = Fingers()
        assertEquals(3f, two.size(listOf(f(1, 100f), f(2, 200f)), listOf(f(1, 50f), f(2, 250f)), listOf(f(1, 0f), f(2, 300f))), .001f)
        assertEquals(1f / 3, two.size(listOf(f(1, 100f), f(2, 200f))), .001f)
    }

    @Test fun `a second pinch in the same touch goes on from where the first ended`() {
        val hand = Fingers()
        val large = hand.size(listOf(f(1, 100f), f(2, 200f)), listOf(f(1, 100f), f(2, 400f)))
        assertEquals(3f, large, .001f)
        // One lifts, and comes down again wide apart, to pinch back out.
        val back = hand.size(listOf(f(1, 100f)), listOf(f(1, 100f), f(3, 400f)), listOf(f(1, 100f), f(3, 200f)))
        assertEquals("all the way back", 1f, large * back, .001f)
    }

    @Test fun `a third finger is not one of the two, and one of the two leaving moves nothing`() {
        val hand = Fingers()
        hand.move(listOf(f(1, 100f), f(2, 200f)))
        assertEquals(1f, hand.move(listOf(f(9, 900f), f(1, 100f), f(2, 200f))).ratio, .001f)
        assertEquals("still those two", 2f, hand.move(listOf(f(9, 500f), f(1, 100f), f(2, 300f))).ratio, .001f)
        val s = hand.move(listOf(f(9, 500f), f(2, 300f)))
        assertEquals(1f, s.ratio, .001f)
        assertEquals(0f, s.dx, .001f)
        assertEquals("the two there are now", 2f, hand.move(listOf(f(9, 700f), f(2, 300f))).ratio, .001f)
    }

    @Test fun `the finger left over moves the page, from where it is`() {
        val hand = Fingers()
        hand.move(listOf(f(1, 100f, 10f), f(2, 200f, 10f)))
        hand.move(listOf(f(2, 200f, 10f))).let { assertFalse(it.two); assertEquals("no jump to it", 0f, it.dx, 0f) }
        hand.move(listOf(f(2, 230f, 5f))).let { assertEquals(30f, it.dx, .001f); assertEquals(-5f, it.dy, .001f) }
        assertEquals(0f, hand.move(emptyList()).dx, 0f)
        assertEquals("a new touch begins afresh", 0f, hand.move(listOf(f(3, 900f))).dx, 0f)
    }

    @Test fun `fingers that touch throw nothing about`() {
        val hand = Fingers()
        hand.move(listOf(f(1, 100f), f(2, 101f)))
        assertTrue(hand.move(listOf(f(1, 100f), f(2, 200f))).ratio == 1f)
    }
}
