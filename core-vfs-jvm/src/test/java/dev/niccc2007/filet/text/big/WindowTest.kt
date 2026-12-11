package dev.niccc2007.filet.text.big

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The editor's view of a part of the file, and every edit mapped back to exact file bytes. */
class WindowTest {

    private val utf8 = BigEncoding("UTF-8", false)

    private fun Pieces.all(): ByteArray {
        val b = ByteArray(length.toInt())
        read(0, b, 0, b.size)
        return b
    }

    @Test fun `a huge line is shown in rows that are never saved`() {
        val line = "{\"k\":\"" + "v".repeat(5_000) + "\"}"
        val doc = Pieces(MemorySource(line.toByteArray()))
        val w = Window.around(doc, utf8, 0)
        val shown = w.text()
        assertTrue("rows of at most WRAP", shown.split('\n').all { it.length <= Window.WRAP })
        assertEquals(line, w.realText(0, shown.length))
        // Typing on the third row goes into the one line, at the right byte.
        val at = shown.indexOf('\n', shown.indexOf('\n') + 1) + 1
        val before = w.realText(0, at).length
        val e = w.apply(at, at, "X")!!
        doc.replace(e.at, e.length, e.bytes)
        assertEquals(line.substring(0, before) + "X" + line.substring(before), String(doc.all()))
    }

    @Test fun `deleting a virtual break changes nothing in the file`() {
        val doc = Pieces(MemorySource("a".repeat(3_000).toByteArray()))
        val w = Window.around(doc, utf8, 0)
        val br = w.wraps()[0]
        assertNull(w.apply(br, br + 1, ""))
        assertEquals(3_000L, doc.length)
    }

    @Test fun `an invalid byte keeps its one byte, and edits after it land in place`() {
        val bytes = "ab".toByteArray() + byteArrayOf(0xFF.toByte()) + "cd".toByteArray()
        val doc = Pieces(MemorySource(bytes))
        val w = Window.around(doc, utf8, 0)
        assertEquals("ab\uFFFDcd", w.text())
        val e = w.apply(4, 4, "Z")!!
        assertEquals(4L, e.at)
        doc.replace(e.at, e.length, e.bytes)
        assertArrayEquals("ab".toByteArray() + byteArrayOf(0xFF.toByte()) + "cZd".toByteArray(), doc.all())
    }

    @Test fun `rows never split a character, and a CRLF stays whole`() {
        val emoji = "\uD83D\uDC4D"
        val line = "x".repeat(999) + emoji + "y".repeat(1_500) + "\r\n" + "end"
        val doc = Pieces(MemorySource(line.toByteArray()))
        val w = Window.around(doc, utf8, 0)
        val shown = w.text()
        for (b in w.wraps()) {
            assertTrue("no break inside a pair", !Character.isLowSurrogate(shown[b + 1]))
            assertTrue("no break after a CR", shown[b - 1] != '\r')
        }
        assertEquals(line, w.realText(0, shown.length))
    }

    @Test fun `utf-8 offsets count every byte of a multi-byte character`() {
        val doc = Pieces(MemorySource("é\uD83D\uDE00z".toByteArray()))
        val w = Window.around(doc, utf8, 0)
        assertEquals(2L, w.offsetOf(1))
        assertEquals(6L, w.offsetOf(3))
        assertEquals(3, w.indexOf(6))
    }

    @Test fun `a window far into a file starts at a line start near the point`() {
        val text = (0 until 50_000).joinToString("") { "line $it\n" }
        val doc = Pieces(MemorySource(text.toByteArray()))
        val target = text.indexOf("line 40000\n").toLong() + 3
        val w = Window.around(doc, utf8, target, 64 * 1024)
        assertTrue(!w.midLine)
        assertEquals('l', w.text()[0])
        assertTrue(w.start <= target && w.end > target)
    }

    @Test fun `utf-16 windows decode whole units and map back to even bytes`() {
        val le = BigEncoding("UTF-16LE", false)
        val bytes = "ab\ncd".toByteArray(Charsets.UTF_16LE)
        val doc = Pieces(MemorySource(bytes))
        val w = Window.around(doc, le, 0)
        assertEquals("ab\ncd", w.text())
        val e = w.apply(4, 4, "Q")!!
        assertEquals(8L, e.at)
        doc.replace(e.at, e.length, e.bytes)
        assertEquals("ab\ncQd", String(doc.all(), Charsets.UTF_16LE))
    }
}
