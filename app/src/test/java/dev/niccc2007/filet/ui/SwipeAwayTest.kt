package dev.niccc2007.filet.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeAwayTest {

    private val w = 600f
    private val fling = 1800f

    @Test
    fun `a card at the end moves only toward the end, mirrored right to left`() {
        assertEquals(40f, SwipeAway.bounded(40f, SwipeEdge.END, rtl = false), 0f)
        assertEquals(0f, SwipeAway.bounded(-40f, SwipeEdge.END, rtl = false), 0f)
        assertEquals(-40f, SwipeAway.bounded(-40f, SwipeEdge.END, rtl = true), 0f)
        assertEquals(0f, SwipeAway.bounded(40f, SwipeEdge.END, rtl = true), 0f)
    }

    @Test
    fun `a card at the start moves only toward the start`() {
        assertEquals(-40f, SwipeAway.bounded(-40f, SwipeEdge.START, rtl = false), 0f)
        assertEquals(0f, SwipeAway.bounded(40f, SwipeEdge.START, rtl = false), 0f)
    }

    @Test
    fun `a message from the bottom moves either way`() {
        assertEquals(-40f, SwipeAway.bounded(-40f, SwipeEdge.EITHER, rtl = false), 0f)
        assertEquals(40f, SwipeAway.bounded(40f, SwipeEdge.EITHER, rtl = true), 0f)
    }

    @Test
    fun `far enough goes, short of it springs back`() {
        assertTrue(SwipeAway.gone(w * 0.4f, w, 0f, fling))
        assertTrue(SwipeAway.gone(-w * 0.4f, w, 0f, fling))
        assertFalse(SwipeAway.gone(w * 0.2f, w, 0f, fling))
        assertFalse(SwipeAway.gone(0f, w, 5000f, fling))
    }

    @Test
    fun `a quick flick goes, but not one back the other way`() {
        assertTrue(SwipeAway.gone(30f, w, 2400f, fling))
        assertFalse(SwipeAway.gone(30f, w, -2400f, fling))
        assertFalse(SwipeAway.gone(30f, w, 900f, fling))
    }

    @Test
    fun `it leaves past its own width on the side it was moving, fading as it goes`() {
        assertEquals(720f, SwipeAway.out(250f, w), 0.01f)
        assertEquals(-720f, SwipeAway.out(-250f, w), 0.01f)
        assertEquals(1f, SwipeAway.fade(0f, w), 0f)
        assertEquals(0.2f, SwipeAway.fade(w * 2, w), 0f)
    }
}
