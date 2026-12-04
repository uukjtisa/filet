package dev.niccc2007.filet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundFadeTest {

    @Test
    fun `silent through the hold, while the remade effects settle`() {
        assertEquals(0f, SoundFade.level(0L))
        assertEquals(0f, SoundFade.level(SoundFade.HOLD_MS))
    }

    @Test
    fun `full once the rise is over, and never past it`() {
        assertEquals(1f, SoundFade.level(SoundFade.HOLD_MS + SoundFade.RAMP_MS), 1e-6f)
        assertEquals(1f, SoundFade.level(10_000L), 1e-6f)
    }

    @Test
    fun `the rise only goes up`() {
        var last = 0f
        for (t in 0L..(SoundFade.HOLD_MS + SoundFade.RAMP_MS)) {
            val now = SoundFade.level(t)
            assertTrue("at $t ms: $now after $last", now >= last)
            last = now
        }
    }

    @Test
    fun `equal power, so half way up is above half`() {
        // A quarter sine: at half the rise the level is about 0.71, which reads as one steady
        // rise rather than a slow start.
        val mid = SoundFade.level(SoundFade.HOLD_MS + SoundFade.RAMP_MS / 2)
        assertEquals(0.707f, mid, 0.02f)
    }

    @Test
    fun `over in under a tenth of a second`() {
        assertTrue(SoundFade.HOLD_MS + SoundFade.RAMP_MS <= 100L)
    }
}
