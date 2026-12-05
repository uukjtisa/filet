package dev.niccc2007.filet.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Disk map's pull-down. Bug identified here: a pull all the way down never became full view, and the
 * grip could be dragged past it. Near the bottom the drawer catches and holds now.
 */
class DrawerStopsTest {

    private val full = 400f

    @Test fun `the drag never goes past full view or above folded`() {
        assertEquals(full, DrawerStops.follow(250f, 2000f, full))
        assertEquals(0f, DrawerStops.follow(100f, -900f, full))
        assertEquals(180f, DrawerStops.follow(100f, 80f, full))
    }

    @Test fun `it catches past 85 percent and lets go only under 78`() {
        assertFalse(DrawerStops.caught(false, 330f, full))
        assertTrue(DrawerStops.caught(false, 340f, full))
        assertTrue(DrawerStops.caught(true, 320f, full))
        assertFalse(DrawerStops.caught(true, 300f, full))
    }

    @Test fun `a caught release is full view, a release at full height too`() {
        assertEquals(full, DrawerStops.release(345f, 0f, full, caught = true))
        assertEquals(full, DrawerStops.release(full, 0f, full, caught = false))
    }

    @Test fun `a slow release settles near a stop, folds when short, else stays`() {
        val half = DrawerStops.half(full)
        assertEquals(200f, half)
        assertEquals(half, DrawerStops.release(230f, 0.2f, full, caught = false))
        assertEquals(0f, DrawerStops.release(50f, 0f, full, caught = false))
        assertEquals(290f, DrawerStops.release(290f, 0f, full, caught = false))
    }

    @Test fun `a flick goes on to the next stop that way`() {
        assertEquals(full, DrawerStops.release(220f, 1.5f, full, caught = false))
        assertEquals(200f, DrawerStops.release(120f, 2f, full, caught = false))
        assertEquals(0f, DrawerStops.release(180f, -2f, full, caught = false))
        assertEquals(200f, DrawerStops.release(300f, -2f, full, caught = false))
    }

    @Test fun `half is never taller than 250`() {
        assertEquals(250f, DrawerStops.half(700f))
    }

    @Test fun `a snap is quicker when short and at most 420 ms`() {
        assertEquals(220, DrawerStops.snapMillis(50f))
        assertEquals(420, DrawerStops.snapMillis(900f))
    }
}
