package dev.niccc2007.filet.handlers.big

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** The gutter's lines in big-file mode: real lines counted, wrapped rows marked, sora's line ends. */
class RowsTest {

    @Test
    fun `real lines count up, a wrapped row is marked, and CRLF and a lone CR each end one line`() {
        // a\nbb<wrap>bb\r\nc\rd
        val text = "a\nbb\nbb\r\nc\rd"
        val wrapAt = 4
        assertArrayEquals(intArrayOf(0, 1, -1, 2, 3), Rows.of(text, midLine = false) { it == wrapAt })
    }

    @Test
    fun `a window that starts inside a line marks its first row as wrapped`() {
        assertArrayEquals(intArrayOf(-1, 1), Rows.of("tail\nnext", midLine = true) { false })
    }
}
