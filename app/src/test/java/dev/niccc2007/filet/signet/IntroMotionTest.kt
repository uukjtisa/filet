package dev.niccc2007.filet.signet

import dev.niccc2007.filet.icons.AppIconSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The opening: every design has its own motion, and every motion ends with the icon whole. */
class IntroMotionTest {

    private val designs = AppIconSet.DESIGNS.map { it.first }

    @Test fun `every design in the picker has a motion of its own`() {
        assertEquals(designs.toSet(), IntroMotion.MOTIONS.keys)
    }

    @Test fun `every design ends assembled, and stays so`() {
        for (d in designs) {
            for (t in listOf(IntroMotion.ICON_MS, IntroMotion.CURTAIN_FROM, IntroMotion.SEQUENCE_MS, 60_000f)) {
                assertTrue("$d is not at rest at $t ms: ${IntroMotion.frame(d, t)}", IntroMotion.frame(d, t).assembled)
            }
        }
    }

    @Test fun `every design actually moves on the way`() {
        for (d in designs) {
            val early = (0..10).map { IntroMotion.frame(d, it * IntroMotion.ICON_MS / 12f) }
            assertTrue("$d never moves", early.any { !it.assembled })
        }
    }

    @Test fun `no two designs arrive the same way`() {
        // Sampled across the arrival: two designs that draw the same frames are one motion twice.
        val tracks = designs.associateWith { d -> (1..8).map { IntroMotion.frame(d, it * 120f) } }
        for ((a, ta) in tracks) for ((b, tb) in tracks) {
            if (a < b) assertFalse("$a and $b move the same way", ta == tb)
        }
    }

    @Test fun `the default only fades in`() {
        for (i in 0..12) {
            val f = IntroMotion.frame(AppIconSet.DEFAULT_DESIGN, i * 100f)
            assertEquals(0f, f.rotationZ, 0f)
            assertEquals(0f, f.rotationY, 0f)
            assertEquals(0f, f.burst, 0f)
            assertEquals(0f, f.ghosts, 0f)
            assertEquals(1f, f.reveal, 0f)
        }
    }

    @Test fun `the lit design bursts and keeps a glow`() {
        val mid = IntroMotion.frame("r4lit", 500f)
        assertTrue(mid.burst > 0f && mid.burst < 1f)
        assertEquals(IntroMotion.LIT_GLOW, IntroMotion.frame("r4lit", IntroMotion.ICON_MS).halo, 0.0001f)
    }

    @Test fun `nothing is still moving when the curtain lifts`() {
        assertTrue(IntroMotion.ICON_MS <= IntroMotion.CURTAIN_FROM)
        assertEquals(1f, IntroMotion.trace(IntroMotion.CURTAIN_FROM), 0f)
        assertEquals(1f, IntroMotion.fill(IntroMotion.CURTAIN_FROM), 0f)
        assertEquals(0f, IntroMotion.curtain(IntroMotion.CURTAIN_FROM, null), 0f)
        for (i in IntroMotion.NAME.indices) {
            assertEquals("letter $i traced", 1f, IntroMotion.letterTrace(IntroMotion.CURTAIN_FROM, i), 0f)
            assertEquals("letter $i solid", 1f, IntroMotion.letterFill(IntroMotion.CURTAIN_FROM, i), 0f)
            assertEquals("letter $i settled", 1f, IntroMotion.letterRise(IntroMotion.CURTAIN_FROM, i), 0f)
        }
        assertEquals("the light has passed", 1f, IntroMotion.sheen(IntroMotion.CURTAIN_FROM), 0f)
    }

    @Test fun `the letters are written in order and overlap, each filling as its own trace closes`() {
        val n = IntroMotion.NAME.length
        for (i in 1 until n) {
            // Letter i has started while letter i - 1 is still being traced.
            val start = IntroMotion.WORD_FROM + i * IntroMotion.LETTER_STAGGER + 1f
            assertTrue("letter $i is under way", IntroMotion.letterTrace(start, i) > 0f)
            assertTrue("letter ${i - 1} is not finished", IntroMotion.letterTrace(start, i - 1) < 1f)
            assertEquals("letter ${i + 1} has not started", 0f, if (i + 1 < n) IntroMotion.letterTrace(start, i + 1) else 0f, 0f)
        }
        // Nothing of the name before its time; a letter fills only once most of it is traced.
        assertEquals(0f, IntroMotion.letterTrace(IntroMotion.WORD_FROM, 0), 0f)
        val fillStart = IntroMotion.WORD_FROM + IntroMotion.LETTER_TRACE - IntroMotion.LETTER_FILL_LEAD
        assertEquals(0f, IntroMotion.letterFill(fillStart, 0), 0f)
        assertTrue(IntroMotion.letterTrace(fillStart, 0) > 0.8f)
        // The light starts once the first letters are solid, and ends before the curtain.
        assertTrue(IntroMotion.letterFill(IntroMotion.SHEEN_FROM, 0) >= 1f)
        assertTrue(IntroMotion.SHEEN_FROM + IntroMotion.SHEEN <= IntroMotion.CURTAIN_FROM)
    }

    @Test fun `a stalled frame pauses the opening instead of jumping it`() {
        assertEquals(16.7f, IntroMotion.step(0f, 16.7f), 0.001f)
        // A start that stalled for most of a second moves the timeline one step, not to the end.
        assertEquals(100f + IntroMotion.MAX_STEP_MS, IntroMotion.step(100f, 900f), 0f)
        // A clock that steps back never runs the opening backwards.
        assertEquals(100f, IntroMotion.step(100f, -5f), 0f)
        assertTrue(IntroMotion.MAX_STEP_MS >= 1000f / 30f)
    }

    @Test fun `it ends on time, sooner when tapped, and the failsafe is later than both`() {
        assertFalse(IntroMotion.over(IntroMotion.SEQUENCE_MS - 1f, null))
        assertTrue(IntroMotion.over(IntroMotion.SEQUENCE_MS, null))
        // Tapped at 400 ms: a short fade, then over.
        assertEquals(1f, IntroMotion.curtain(400f + IntroMotion.SKIP_MS, 400f), 0f)
        assertFalse(IntroMotion.over(400f + IntroMotion.SKIP_MS - 1f, 400f))
        assertTrue(IntroMotion.over(400f + IntroMotion.SKIP_MS, 400f))
        assertTrue(IntroMotion.FAILSAFE_MS > IntroMotion.SEQUENCE_MS)
        // The hard ceiling leaves the soft one's fade time to run.
        assertTrue(IntroMotion.HARD_FAILSAFE_MS >= IntroMotion.FAILSAFE_MS + IntroMotion.SKIP_MS.toLong())
    }

    @Test fun `it plays once, from the launcher, with the setting on and animations on`() {
        assertTrue(IntroMotion.shouldPlay(played = false, launcher = true, enabled = true, animationsOff = false))
        assertFalse("a rotation or a second screen", IntroMotion.shouldPlay(true, true, true, false))
        assertFalse("a file opened from another app", IntroMotion.shouldPlay(false, false, true, false))
        assertFalse("turned off in Settings", IntroMotion.shouldPlay(false, true, false, false))
        assertFalse("the phone's animations are off", IntroMotion.shouldPlay(false, true, true, true))
    }
}
