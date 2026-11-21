package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One wrapped row is measured over a bounded window. See [WrapWindow]. */
class WrapWindowTest {

    private val none = { _: Int -> false }

    @Test fun `a row on a long line is measured over the first window only`() {
        assertEquals(1000 + WrapWindow.FIRST, WrapWindow.first(1000, 395_000, none))
    }

    @Test fun `near the line's end the window stops at the end`() {
        assertEquals(395_000, WrapWindow.first(394_900, 395_000, none))
    }

    @Test fun `the width running out inside the window is the answer`() {
        assertNull(WrapWindow.grow(0, 395_000, 512, 48, none))
    }

    @Test fun `a window that fit whole is doubled`() {
        assertEquals(1024, WrapWindow.grow(0, 395_000, 512, 512, none))
        assertEquals(100 + 2048, WrapWindow.grow(100, 395_000, 100 + 1024, 100 + 1024, none))
    }

    @Test fun `a window that already reached the end is the answer`() {
        assertNull(WrapWindow.grow(0, 300, 300, 300, none))
    }

    @Test fun `doubling stops at the line's end`() {
        assertEquals(700, WrapWindow.grow(0, 700, 512, 512, none))
    }

    @Test fun `a window never splits a surrogate pair`() {
        val highAt511 = { i: Int -> i == 511 }
        assertEquals(513, WrapWindow.first(0, 10_000, highAt511))
    }

    /** The row found through the windows is the row a whole-line measure finds. */
    @Test fun `windows find the same row as measuring the whole line`() {
        val widths = FloatArray(5000) { if (it % 7 == 0) 3f else 9f }
        fun fit(start: Int, end: Int, target: Float): Int {
            var w = 0f
            for (i in start until end) { w += widths[i]; if (w > target) return i }
            return end
        }
        for (target in listOf(300f, 4000f, 20_000f, 60_000f)) {
            for (start in listOf(0, 1234, 4900)) {
                var cut = WrapWindow.first(start, widths.size, none)
                var found: Int
                while (true) {
                    found = fit(start, cut, target)
                    cut = WrapWindow.grow(start, widths.size, cut, found, none) ?: break
                }
                assertEquals("target $target from $start", fit(start, widths.size, target), found)
            }
        }
    }
}
