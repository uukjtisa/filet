package dev.niccc2007.filet.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeFadeTest {

    @Test
    fun `nothing of the strip shows at the very edge and all of it at the fade's inner end`() {
        assertEquals(0f, EdgeFade.alphaAt(0f), 1e-4f)
        assertEquals(1f, EdgeFade.alphaAt(1f), 1e-4f)
    }

    @Test
    fun `the fade never brightens towards the edge`() {
        var last = 0f
        for (i in 0..100) {
            val a = EdgeFade.alphaAt(i / 100f)
            assertTrue("dips at ${i / 100f}", a >= last - 1e-5f)
            last = a
        }
    }

    @Test
    fun `under the chevron the strip is faint enough for the chevron to read`() {
        // The chevron's tap box is 28 of the fade's 44 dp, the chevron itself centred in it, so
        // it covers up to about 0.45 of the way in.
        for (i in 0..45) assertTrue(EdgeFade.alphaAt(i / 100f) <= 0.2f + 1e-4f)
    }

    @Test
    fun `outside the fade the value is held at its ends`() {
        assertEquals(0f, EdgeFade.alphaAt(-3f), 1e-4f)
        assertEquals(1f, EdgeFade.alphaAt(7f), 1e-4f)
    }
}
