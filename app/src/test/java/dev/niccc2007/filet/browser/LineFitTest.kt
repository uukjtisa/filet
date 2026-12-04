package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * A title kept on one line at any length: smaller rather than wrapped or cut. The fitting is the
 * one [FittedLine] runs, given a model of a line's width in place of a real text measure.
 */
class LineFitTest {

    /** A line [chars] long at [emPerChar] em a character, plus [fixedPx] that does not scale (kerning). */
    private fun line(chars: Int, emPerChar: Float, pxPerSp: Float = 2.75f, fixedPx: Float = 0f) =
        { sp: Float -> chars * emPerChar * sp * pxPerSp + fixedPx }

    private fun fitted(start: Float, avail: Float, width: (Float) -> Float) =
        LineFit.fit(start, avail, { sp -> sp to width(sp) }) { it.second }

    @Test fun a_line_that_fits_keeps_its_size() {
        val f = fitted(32f, 900f, line(10, 0.5f))
        assertEquals(32f, f.sp)
    }

    @Test fun a_long_line_shrinks_in_proportion_to_a_quarter_sp() {
        // 40 characters at 0.5 em: 1,760 px at 32 sp, in 880 px -> 16 sp.
        val f = fitted(32f, 880f, line(40, 0.5f))
        assertEquals(16f, f.sp)
        assertTrue(f.laid.second <= 880f)
    }

    @Test fun a_size_never_rises_above_the_start() {
        assertEquals(32f, LineFit.sp(32f, 100f, 900f))
        assertEquals(32f, LineFit.sp(32f, 900f, 900f))
    }

    @Test fun width_that_does_not_scale_is_stepped_off() {
        // A fixed 30 px the proportion cannot see: the first guess overflows and steps take it in.
        val f = fitted(32f, 880f, line(40, 0.5f, fixedPx = 30f))
        assertTrue(f.sp < 16f)
        assertTrue(f.laid.second <= 880f)
    }

    @Test fun nothing_to_fit_in_keeps_the_start_and_does_not_throw() {
        assertEquals(32f, LineFit.sp(32f, 500f, 0f))
        assertEquals(1f, LineFit.squeeze(500f, 0f), 0f)
    }

    @Test fun the_squeeze_takes_only_what_is_left() {
        assertEquals(1f, LineFit.squeeze(800f, 900f), 0f)
        assertEquals(0.5f, LineFit.squeeze(1800f, 900f), 1e-6f)
    }

    @Test fun measures_are_bounded() {
        var n = 0
        LineFit.fit(32f, 10f, { sp -> n++; sp * 1000f }) { it }
        assertTrue("measured $n times", n <= 2 + LineFit.MAX_STEPS)
    }

    /**
     * The guardrail: any name up to 255 characters (the longest a file name can be), any width a
     * band can have, any face from narrow to wide, kerning or not - the line as drawn (after the
     * squeeze) is never wider than its room, never above the start size, and never zero.
     */
    @Test fun no_name_of_any_length_ever_overflows() {
        val r = Random(20261204)
        repeat(5_000) {
            val start = 8f + r.nextFloat() * 32f
            val avail = 40f + r.nextFloat() * 1400f
            val chars = 1 + r.nextInt(255)
            val em = 0.3f + r.nextFloat() * 0.8f
            val fixed = r.nextFloat() * 40f
            val f = fitted(start, avail, line(chars, em, fixedPx = fixed))
            val drawn = f.laid.second * LineFit.squeeze(f.laid.second, avail)
            assertTrue("start $start avail $avail chars $chars: drew $drawn", drawn <= avail + 0.01f)
            assertTrue(f.sp <= start && f.sp >= LineFit.STEP_SP)
            if (line(chars, em, fixedPx = fixed)(start) <= avail) assertEquals(start, f.sp)
        }
    }
}
