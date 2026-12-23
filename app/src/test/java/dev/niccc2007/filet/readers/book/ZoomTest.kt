package dev.niccc2007.filet.readers.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomTest {
    @Test fun `many small steps in and as many out end where they began`() {
        var z = Zoom()
        repeat(200) { z = z.pinched(1.005f, .2f, -.1f, 0f, 0f) }
        assertTrue("none of them too small to count", z.scale > 2.6f)
        repeat(260) { z = z.pinched(1 / 1.005f, .2f, -.1f, 0f, 0f) }
        assertEquals(Zoom(), z.held())
    }

    @Test fun `closed past its own size, it grows again at once`() {
        val z = Zoom().pinched(.3f, 0f, 0f, 0f, 0f)
        assertEquals(1f, z.scale, 0f)
        assertEquals(1.5f, z.pinched(1.5f, 0f, 0f, 0f, 0f).held().scale, .001f)
    }

    @Test fun `what is under the fingers stays under them`() {
        val a = Zoom(2f, .1f, 0f)
        val b = a.pinched(1.5f, .3f, .2f, .05f, 0f)
        // A spot of the page lies at its place times the size, moved by where the page is.
        val spot = (.25f - a.x) / a.scale
        assertEquals(.3f, spot * b.scale + b.x, .001f)
        assertEquals("never past its edge", 1f, Zoom(3f, .9f, 0f).moved(.5f, 0f).x, 0f)
    }
}
