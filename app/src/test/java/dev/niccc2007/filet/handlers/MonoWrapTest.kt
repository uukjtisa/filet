package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A plain ASCII row in a monospace font is cut by arithmetic. See [MonoWrap]. */
class MonoWrapTest {

    private val plain = { _: Int -> true }

    /** What measuring finds: the last offset whose run of [cw]-wide characters still fits. */
    private fun measured(target: Float, cw: Float, start: Int, end: Int): Int {
        var at = start
        var width = 0f
        while (at < end && width + cw <= target) { width += cw; at++ }
        return at
    }

    @Test
    fun `the cut is the one measuring finds, over several widths and starts`() {
        for (cw in listOf(7f, 8.5f, 13.25f)) {
            for (target in listOf(cw, 100f, 333.3f, 1080f)) {
                for (start in listOf(0, 17, 394_000)) {
                    val end = 395_000
                    assertEquals("cw=$cw target=$target start=$start", measured(target, cw, start, end), MonoWrap.fit(target, cw, start, end, plain))
                }
            }
        }
    }

    @Test
    fun `the end of the line ends the row`() {
        assertEquals(1000, MonoWrap.fit(1080f, 8f, 990, 1000, plain))
    }

    @Test
    fun `a tab or a character outside ASCII inside the row sends it to measuring`() {
        val text = "abc\tdef"
        assertNull(MonoWrap.fit(80f, 8f, 0, text.length) { MonoWrap.plain(text[it]) })
        val accented = "café au lait"
        assertNull(MonoWrap.fit(800f, 8f, 0, accented.length) { MonoWrap.plain(accented[it]) })
    }

    @Test
    fun `what comes after the row does not matter`() {
        val text = "abcdefghé"
        assertEquals(5, MonoWrap.fit(40f, 8f, 0, text.length) { MonoWrap.plain(text[it]) })
    }

    @Test
    fun `less than one character of room is left to measuring`() {
        assertNull(MonoWrap.fit(5f, 8f, 0, 10, plain))
        assertNull(MonoWrap.fit(80f, 8f, 10, 10, plain))
    }

    @Test
    fun `only a font whose printable characters are all one width counts as monospace`() {
        assertEquals(8f, MonoWrap.uniform(FloatArray(95) { 8f }))
        assertNull(MonoWrap.uniform(FloatArray(95) { if (it == 73) 3f else 8f }))
        assertNull(MonoWrap.uniform(FloatArray(0)))
        assertNull(MonoWrap.uniform(FloatArray(95)))
        assertEquals(95, MonoWrap.ASCII.length)
        assertEquals(' ', MonoWrap.ASCII.first())
        assertEquals('~', MonoWrap.ASCII.last())
    }
}
