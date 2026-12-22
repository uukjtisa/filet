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
        assertEquals("as whole as any answer: only a Range has parts", 200, part.status)
        assertEquals("1000", part.headers[DocBytes.SIZE])
        assertEquals("100", part.headers["Content-Length"])
        assertArrayEquals(all.copyOfRange(100, 200), part.body.readBytes())
        assertEquals("read from there, not from the start", listOf(0L, 100L), opened)
    }

    @Test fun `past the end, and up to it`() {
        assertArrayEquals(all.copyOfRange(990, 1_000), doc.serve(990, 5_000).body.readBytes())
        assertArrayEquals(all.copyOfRange(990, 1_000), doc.serve(990, null).body.readBytes())
        assertEquals("1000", doc.serve(1_000, null).let { assertEquals(416, it.status); it.headers[DocBytes.SIZE] })
    }

    @Test fun `read a byte at a time, and skipped, it still ends where it should`() {
        val s = doc.serve(10, 14).body
        assertEquals(all[10].toInt() and 0xff, s.read())
        assertEquals(2, s.skip(2))
        assertEquals(2, s.available())
        assertEquals(2, s.readBytes().size)
        assertEquals(-1, s.read())
    }

    /**
     * As Android's WebView reads what it is answered with (`AndroidStreamReaderURLLoader`): it takes
     * `available` for the length, and skips to the start of a Range by itself, whatever the answer says.
     * Null where the page's fetch would fail.
     */
    private fun asWebView(origin: ReaderOrigin, url: String, range: Long? = null, from: DocBytes = doc): Pair<Int, ByteArray>? {
        val ask = origin.ask("GET", url, if (range == null) emptyMap() else mapOf("Range" to "bytes=$range-"), emptySet())
        if (ask !is ReaderOrigin.Ask.Document) return null
        val body = from.serve(ask.from, ask.to).body
        val length = body.available()
        var left = range ?: 0
        if (length in 1..left) return null
        while (left > 0) { val n = body.skip(left); if (n <= 0) return null; left -= n }
        return length to body.readBytes()
    }

    @Test fun `every piece reaches the page through a phone's WebView`() {
        val o = ReaderOrigin()
        for ((a, z) in listOf(0 to 9, 10 to 19, 500 to 999, 999 to 5_000)) {
            val (length, got) = asWebView(o, "${o.documentUrl}?from=$a&to=$z")!!
            val want = all.copyOfRange(a, minOf(z + 1, all.size))
            assertArrayEquals("$a to $z", want, got)
            assertEquals("the length it is told", want.size, length)
        }
        assertArrayEquals(all, asWebView(o, o.documentUrl)!!.second)
    }

    @Test fun `a stream that never says what is ready still says its length`() {
        val quiet = DocBytes(1_000) { at -> object : ByteArrayInputStream(all, at.toInt(), all.size - at.toInt()) { override fun available() = 0 } }
        val o = ReaderOrigin()
        assertEquals(100, asWebView(o, "${o.documentUrl}?from=100&to=199", from = quiet)!!.first)
        assertEquals(1_000, asWebView(o, o.documentUrl, from = quiet)!!.first)
    }

    @Test fun `a file of unknown size is only served whole`() {
        val u = DocBytes(-1) { ByteArrayInputStream(all) }
        assertEquals(200, u.serve(5, 9).status)
        assertEquals("and says nothing of its size", null, u.serve(null, null).headers[DocBytes.SIZE])
    }
}
