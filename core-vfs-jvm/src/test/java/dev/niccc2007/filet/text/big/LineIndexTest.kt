package dev.niccc2007.filet.text.big

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Lines found from one count per 64 KB block, in UTF-8 and UTF-16. */
class LineIndexTest {

    private val utf8 = BigEncoding("UTF-8", false)

    @Test fun `counts lines across blocks and finds any line's start`() {
        // 30,000 lines of varied length cross several 64 KB blocks.
        val sb = StringBuilder()
        val starts = ArrayList<Int>()
        // 30k lines of nothing
        for (i in 0 until 30_000) {
            starts += sb.length
            sb.append("line ").append(i).append(" ").append("x".repeat(i % 37)).append('\n')
        }
        val bytes = sb.toString().toByteArray()
        val idx = LineIndex(MemorySource(bytes), utf8)
        assertNull("nothing counted yet", idx.lineStart(10_000))
        idx.run()
        assertEquals(30_000L, idx.newlines)
        for (line in listOf(0, 1, 9_999, 20_000, 29_999)) {
            assertEquals(starts[line].toLong(), idx.lineStart(line.toLong()))
        }
        assertEquals(20_000L, idx.newlinesBefore(starts[20_000].toLong()))
    }

    @Test fun `one huge line costs nothing extra`() {
        val bytes = ByteArray(300_000) { 'a'.code.toByte() }
        val idx = LineIndex(MemorySource(bytes), utf8)
        idx.run()
        assertEquals(0L, idx.newlines)
        assertNull(idx.lineStart(1))
    }

    @Test fun `utf-16 counts only whole code units`() {
        val le = BigEncoding("UTF-16LE", false)
        // U+0A0A has bytes 0A 0A: not a newline in UTF-16, though both bytes are 0x0A.
        val s = "a\n\u0A0Ab\nc"
        val bytes = s.toByteArray(Charsets.UTF_16LE)
        val idx = LineIndex(MemorySource(bytes), le)
        idx.run()
        assertEquals(2L, idx.newlines)
        assertEquals(4L, idx.lineStart(1))
    }
}
