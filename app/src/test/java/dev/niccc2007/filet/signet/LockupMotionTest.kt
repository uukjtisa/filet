package dev.niccc2007.filet.signet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockupMotionTest {

    @Test
    fun `the arrival is the opening's and settles once its light has crossed the name`() {
        assertFalse(LockupMotion.settled(IntroMotion.SHEEN_FROM + IntroMotion.SHEEN))
        assertTrue(LockupMotion.settled(LockupMotion.SETTLED_AT))
        // The name is whole by then, so the idle starts from the finished mark.
        assertEquals(1f, IntroMotion.fill(LockupMotion.SETTLED_AT), 0f)
    }

    @Test
    fun `the idle loops start and end at rest`() {
        assertEquals(0f, LockupMotion.float(0f), 1e-4f)
        assertEquals(1f, LockupMotion.float(LockupMotion.FLOAT_MS / 2), 1e-4f)
        assertEquals(0f, LockupMotion.float(LockupMotion.FLOAT_MS), 1e-4f)
        assertEquals(1f, LockupMotion.breathe(0f), 1e-4f)
        assertEquals(1f - LockupMotion.BREATHE_DEPTH, LockupMotion.breathe(LockupMotion.BREATHE_MS / 2), 1e-4f)
    }

    @Test
    fun `the idle light crosses the name every nine seconds, the first four in`() {
        assertEquals(0f, LockupMotion.sheen(LockupMotion.SHEEN_FIRST - 1f), 0f)
        assertTrue(LockupMotion.sheen(LockupMotion.SHEEN_FIRST + 200f) in 0.01f..0.99f)
        assertEquals(0f, LockupMotion.sheen(LockupMotion.SHEEN_FIRST + 1000f), 0f)
        assertTrue(LockupMotion.sheen(LockupMotion.SHEEN_FIRST + LockupMotion.SHEEN_EVERY + 200f) in 0.01f..0.99f)
    }

    @Test
    fun `the letters wave one after another and land`() {
        val first = LockupMotion.WAVE_FIRST
        assertEquals(0f, LockupMotion.wave(first - 1f, 0), 0f)
        assertTrue(LockupMotion.wave(first + LockupMotion.WAVE_UP, 0) > 0.9f)
        // The second letter is a step behind.
        assertEquals(0f, LockupMotion.wave(first + LockupMotion.WAVE_STEP - 1f, 1), 0f)
        assertEquals(0f, LockupMotion.wave(first + 2 * LockupMotion.WAVE_UP + 1f, 0), 0f)
        assertTrue(LockupMotion.wave(first + LockupMotion.WAVE_EVERY + LockupMotion.WAVE_UP, 0) > 0.9f)
    }

    @Test
    fun `it settles after twenty seconds without a jump, and rests exactly where the idle begins`() {
        val rest = LockupMotion.IDLE_MS + LockupMotion.CALM_MS
        assertFalse(LockupMotion.resting(rest - 1f))
        assertTrue(LockupMotion.resting(rest))
        // Starting again from the beginning is then no jump either.
        assertEquals(LockupMotion.float(0f), LockupMotion.float(rest), 0f)
        assertEquals(LockupMotion.breathe(0f), LockupMotion.breathe(rest), 0f)
        // The light has crossed and the letters have landed by themselves before they are held off.
        assertEquals(0f, LockupMotion.sheen(LockupMotion.IDLE_MS - 1f), 0f)
        for (i in IntroMotion.NAME.indices) assertEquals("letter $i", 0f, LockupMotion.wave(LockupMotion.IDLE_MS - 1f, i), 0f)
        // No frame of a 60 Hz display moves it further while settling than it does while idling.
        fun most(from: Float, to: Float, at: (Float) -> Float) = generateSequence(from) { it + 16f }.takeWhile { it < to }.maxOf { kotlin.math.abs(at(it + 16f) - at(it)) }
        for (at in listOf<(Float) -> Float>(LockupMotion::float, LockupMotion::breathe)) {
            assertTrue(most(LockupMotion.IDLE_MS, rest, at) < 3f * most(0f, 7_000f, at))
        }
    }

    @Test
    fun `a tap opens the front, holds it open, and closes it again`() {
        assertEquals(1f, LockupMotion.open(0f), 0f)
        assertEquals(LockupMotion.FRONT_OPEN, LockupMotion.open(LockupMotion.OPEN_MS * 0.5f), 1e-4f)
        assertEquals(1f, LockupMotion.open(LockupMotion.OPEN_MS), 0f)
        assertTrue(LockupMotion.opening(10f))
        assertFalse(LockupMotion.opening(LockupMotion.OPEN_MS + 1f))
        assertFalse(LockupMotion.opening(-1f))
    }

    @Test
    fun `the files are hidden until their hop, peak a third of the way, and are gone after`() {
        for (i in 0..2) {
            val from = LockupMotion.HOP_FROM[i]
            assertEquals(0f, LockupMotion.hop(from - 1f, i).alpha, 0f)
            val peak = LockupMotion.hop(from + LockupMotion.HOP_MS * 0.35f, i)
            assertEquals(1f, peak.alpha, 0f)
            assertTrue(peak.lift > 0.95f)
            assertEquals(0f, LockupMotion.hop(from + LockupMotion.HOP_MS, i).alpha, 0f)
        }
        // They go one after another.
        assertTrue(LockupMotion.HOP_FROM[0] < LockupMotion.HOP_FROM[1] && LockupMotion.HOP_FROM[1] < LockupMotion.HOP_FROM[2])
    }

    @Test
    fun `the icon opens in the gap between the default folder's back and front`() {
        // The drawable's paths end at 46 and start at 53, inside its 0.8 group about 54.
        val backEnds = (54f + (46f - 54f) * 0.8f) / 108f
        val frontStarts = (54f + (53f - 54f) * 0.8f) / 108f
        assertTrue(LockupMotion.SPLIT > backEnds && LockupMotion.SPLIT < frontStarts)
    }

    @Test
    fun `a poked letter jumps, is traced again, and is back at rest after`() {
        val up = LockupMotion.poke(LockupMotion.POKE_MS * 0.3f)
        assertTrue(up.liftDp > LockupMotion.POKE_DP * 0.95f)
        assertEquals(LockupMotion.Poke.REST, LockupMotion.poke(LockupMotion.POKE_MS))
        assertEquals(0f, LockupMotion.retrace(LockupMotion.POKE_RETRACE_FROM - 1f)!!, 0f)
        assertEquals(1f, LockupMotion.retrace(LockupMotion.POKE_RETRACE_FROM + IntroMotion.LETTER_TRACE)!!, 0f)
        assertNull(LockupMotion.retrace(LockupMotion.POKE_MS))
    }

    @Test
    fun `a tug follows the finger but never past its reach`() {
        assertEquals(0f to 0f, LockupMotion.tug(0f, 0f))
        val (x, y) = LockupMotion.tug(10f, 0f)
        assertTrue(x > 0f && x < 10f)
        assertEquals(0f, y, 0f)
        val (fx, _) = LockupMotion.tug(10_000f, 0f)
        assertTrue(fx <= LockupMotion.TUG_DP && fx > LockupMotion.TUG_DP * 0.99f)
        // Damped below critical, so it overshoots once as it settles, as the mock's spring does.
        assertTrue(LockupMotion.SPRING_RATIO in 0.4f..0.5f)
    }
}
