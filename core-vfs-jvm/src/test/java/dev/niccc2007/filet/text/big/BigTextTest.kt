package dev.niccc2007.filet.text.big

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/** A big file opened, edited and saved: byte for byte outside the edit, its mark kept. */
class BigTextTest {

    @Test fun `a save keeps the byte order mark and every untouched byte`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val body = "first\r\nsecond\r\n".toByteArray() + byteArrayOf(0xC3.toByte()) + "\nthird".toByteArray()
        val t = BigText(MemorySource(bom + body))
        assertEquals("UTF-8", t.enc.charset)
        assertTrue(t.enc.bom)
        val w = t.window(0)
        val e = w.apply(0, 0, "#")!!
        t.doc.replace(e.at, e.length, e.bytes)
        val out = ByteArrayOutputStream()
        assertTrue(t.save(out))
        assertArrayEquals(bom + "#".toByteArray() + body, out.toByteArray())
    }

    @Test fun `a file changed by something else is noticed`() {
        val f = File.createTempFile("bigtext", ".txt")
        try {
            f.writeText("one\ntwo\n")
            // pretend it's old
            f.setLastModified(1_700_000_000_000)
            val t = BigText(FileSource(f))
            assertFalse(t.changedOnDisk())
            f.appendText("three\n")
            assertTrue(t.changedOnDisk())
            t.close()
        } finally {
            f.delete()
        }
    }

    @Test fun `which files need big-file mode`() {
        assertFalse(BigText.wanted(5_000_000, 200))
        assertTrue(BigText.wanted(17_900_000, 200))
        assertTrue(BigText.wanted(3_000_000, 3_000_000))
        assertEquals(5L, BigText.longestLine("ab\nabcde\nx".toByteArray()))
    }

    @Test fun `the stream, a range and a clip source read what the document holds`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val t = BigText(MemorySource(bom + "hello world".toByteArray()))
        t.doc.replace(5, 0, ",".toByteArray())
        assertArrayEquals(bom + "hello, world".toByteArray(), t.stream().readBytes())
        val out = ByteArrayOutputStream()
        assertTrue(t.writeRange(3, 9, out))
        assertEquals("lo, wo", String(out.toByteArray()))
        val clip = t.rangeSource(3, 9)
        val b = ByteArray(6)
        assertEquals(6, clip.readFully(0, b, 0, 6))
        assertEquals("lo, wo", String(b))
    }
}
