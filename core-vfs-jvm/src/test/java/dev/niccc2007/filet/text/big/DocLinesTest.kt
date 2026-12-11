package dev.niccc2007.filet.text.big

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Line numbers of the document as edited: the file's count plus the typed bytes. */
class DocLinesTest {

    private val utf8 = BigEncoding("UTF-8", false)

    @Test fun `line numbers follow edits that add and remove lines`() {
        val text = (0 until 5_000).joinToString("") { "row $it\n" }
        val src = MemorySource(text.toByteArray())
        val doc = Pieces(src)
        val idx = LineIndex(src, utf8)
        val lines = DocLines(doc, idx, utf8)
        assertNull("not counted yet", lines.lines)
        idx.run()
        assertEquals(5_001L, lines.lines)
        val row3 = text.indexOf("row 3\n").toLong()
        assertEquals(3L, lines.lineAt(row3))
        // Two new lines typed at the top.
        doc.replace(0, 0, "a\nb\n".toByteArray())
        assertEquals(5_003L, lines.lines)
        assertEquals(5L, lines.lineAt(row3 + 4))
        assertEquals(4L, lines.lineStart(2))
        assertEquals(row3 + 4, lines.lineStart(5))
        // A line joined away.
        val nl = text.indexOf("\n") + 4L
        doc.replace(nl, 1, ByteArray(0))
        assertEquals(5_002L, lines.lines)
    }
}
