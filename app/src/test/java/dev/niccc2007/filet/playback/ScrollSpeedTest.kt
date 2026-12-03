package dev.niccc2007.filet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a moving list is too fast for full rows. */
class ScrollSpeedTest {

    @Test
    fun `fast above the high mark, and only slow again below the low one`() {
        assertFalse(ScrollSpeed.fast(wasFast = false, pxPerSecond = 2_000f, fastPx = 2_500f, slowPx = 1_200f))
        assertTrue(ScrollSpeed.fast(wasFast = false, pxPerSecond = 3_000f, fastPx = 2_500f, slowPx = 1_200f))
        // Between the two it keeps what it was, so a fling hovering there does not flick rows.
        assertTrue(ScrollSpeed.fast(wasFast = true, pxPerSecond = 2_000f, fastPx = 2_500f, slowPx = 1_200f))
        assertFalse(ScrollSpeed.fast(wasFast = true, pxPerSecond = 1_000f, fastPx = 2_500f, slowPx = 1_200f))
    }

    @Test
    fun `one long frame does not read as a burst`() {
        val steady = ScrollSpeed.smooth(1_000f, movedPx = 16f, seconds = 0.016f)
        assertEquals(1_000f, steady, 1f)
        assertTrue(ScrollSpeed.smooth(1_000f, movedPx = 200f, seconds = 0.016f) < 12_500f)
        assertEquals(1_000f, ScrollSpeed.smooth(1_000f, movedPx = 50f, seconds = 0f), 0f)
    }
}
