package dev.niccc2007.filet.browser

import dev.niccc2007.filet.ui.PxSpan
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockFlowTest {

    // Six entries of 100 px in a 600 px dock.
    private val slot = 100
    private val height = 600

    @Test
    fun `with no camera beside it the entries stack from the top and six fit`() {
        val flow = DockFlow.places(6, slot, height, null, 0)
        assertArrayEquals(intArrayOf(0, 100, 200, 300, 400, 500), flow.tops)
        assertEquals(0, flow.steps)
    }

    @Test
    fun `entries hug the gap above and below, and the gap is the camera's own size`() {
        // The camera beside 150-230: one entry fits above it and three below, so two steps
        // bring the other two in.
        val flow = DockFlow.places(6, slot, height, PxSpan(150, 230), 0)
        assertArrayEquals(intArrayOf(50, 230, 330, 430, 530, 630), flow.tops)
        assertEquals(2, flow.steps)
    }

    @Test
    fun `a step moves one entry across the gap and the rest by one slot`() {
        val flow = DockFlow.places(6, slot, height, PxSpan(150, 230), 1)
        assertArrayEquals(intArrayOf(-50, 50, 230, 330, 430, 530), flow.tops)
    }

    @Test
    fun `at every whole step no entry stands in the gap`() {
        for (gapTop in listOf(0, 40, 150, 260, 470)) {
            val gap = PxSpan(gapTop, gapTop + 80)
            val flow = DockFlow.places(6, slot, height, gap, 0)
            for (step in 0..flow.steps) {
                for (top in DockFlow.places(6, slot, height, gap, step).tops) {
                    assertTrue("step $step, gap $gapTop: entry at $top", top + slot <= gap.top || top >= gap.bottom)
                }
            }
        }
    }

    @Test
    fun `the last step shows the last entry whole`() {
        val gap = PxSpan(150, 230)
        val flow = DockFlow.places(6, slot, height, gap, 0)
        val last = DockFlow.places(6, slot, height, gap, flow.steps).tops.last()
        assertTrue(last + slot <= height)
    }

    @Test
    fun `half way between two steps each entry is half way between its places`() {
        val gap = PxSpan(150, 230)
        val mid = DockFlow.at(6, slot, height, gap, 50)
        // The second entry crosses the gap: from 230 to 50, so 140 half way.
        assertEquals(140, mid[1])
        // The others move half a slot.
        assertEquals(0, mid[0])
        assertEquals(280, mid[2])
    }

    @Test
    fun `the scroll rests on the nearest whole step`() {
        assertEquals(0, DockFlow.snap(49, slot))
        assertEquals(100, DockFlow.snap(50, slot))
        assertEquals(100, DockFlow.snap(149, slot))
        assertEquals(0, DockFlow.snap(-20, slot))
    }
}
