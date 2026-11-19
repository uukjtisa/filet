package dev.niccc2007.filet.portal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a running send says about the time it has left and what it is doing. See [PortalProgress]. */
class PortalProgressTest {

    @Test
    fun `no figure before it settles, before a byte, or once done`() {
        assertNull(PortalProgress.left(10, 100, 1_000))
        assertNull(PortalProgress.left(0, 100, 60_000))
        assertNull(PortalProgress.left(100, 100, 60_000))
    }

    @Test
    fun `the time left from the average so far`() {
        // A quarter in 10 s: 30 s to go.
        assertEquals("about 30 s left", PortalProgress.left(25, 100, 10_000))
        // Half in 4 s: 4 s to go.
        assertEquals("about 4 s left", PortalProgress.left(50, 100, 4_000))
        // A tenth in 20 s: 180 s to go.
        assertEquals("about 3 min left", PortalProgress.left(10, 100, 20_000))
        // A hundredth in 60 s: 99 min to go.
        assertEquals("about 1 h 39 min left", PortalProgress.left(1, 100, 60_000))
        // Exactly two hours.
        assertEquals("about 2 h left", PortalProgress.left(1, 121, 60_000))
    }

    @Test
    fun `seconds over ten go up in fives`() {
        // 11 s to go reads 15, never a figure that ticks every second.
        assertEquals("about 15 s left", PortalProgress.left(50, 61, 50_000))
    }

    @Test
    fun `the line names the file, the piece and the host`() {
        assertEquals("Sealing a.jpg · piece 3 of 12 · to x0.at", PortalProgress.sending("a.jpg", 3, 12, "x0.at"))
        assertEquals("Sealing a.jpg · to Litterbox", PortalProgress.sending("a.jpg", 1, 1, "Litterbox"))
    }
}
