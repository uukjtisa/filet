package dev.niccc2007.filet.readers.page

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream

class DocBytesTest {
    private val all = ByteArray(1_000) { (it % 251).toByte() }
    private var opened = mutableListOf<Long>()
    private val doc = DocBytes(all.size.toLong()) { at -> opened += at; ByteArrayInputStream(all, at.toInt(), all.size - at.toInt()) }

    @Test fun `the whole file, and exactly the part asked for`() {
        assertArrayEquals(all, doc.serve(null, null).body.readBytes())
        val part = doc.serve(100, 199)
        assertEquals(206, part.status)
        assertEquals("bytes 100-199/1000", part.headers["Content-Range"])
        assertArrayEquals(all.copyOfRange(100, 200), part.body.readBytes())
        assertEquals("read from there, not from the start", listOf(0L, 100L), opened)
    }

    @Test fun `past the end, and up to it`() {
        assertArrayEquals(all.copyOfRange(990, 1_000), doc.serve(990, 5_000).body.readBytes())
        assertArrayEquals(all.copyOfRange(990, 1_000), doc.serve(990, null).body.readBytes())
        assertEquals("bytes */1000", doc.serve(1_000, null).let { assertEquals(416, it.status); it.headers["Content-Range"] })
    }

    @Test fun `read a byte at a time, and skipped, it still ends where it should`() {
        val s = doc.serve(10, 14).body
        assertEquals(all[10].toInt() and 0xff, s.read())
        assertEquals(2, s.skip(2))
        assertEquals(2, s.available())
        assertEquals(2, s.readBytes().size)
        assertEquals(-1, s.read())
    }

    @Test fun `a file of unknown size is only served whole`() {
        val u = DocBytes(-1) { ByteArrayInputStream(all) }
        assertEquals(200, u.serve(5, 9).status)
        assertEquals("none", u.serve(null, null).headers["Accept-Ranges"])
    }
}
