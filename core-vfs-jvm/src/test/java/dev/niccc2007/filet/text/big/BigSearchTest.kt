package dev.niccc2007.filet.text.big

import org.junit.Assert.assertEquals
import org.junit.Test

/** Search over a document bigger than one read, with exact byte offsets. */
class BigSearchTest {

    private val utf8 = BigEncoding("UTF-8", false)

    private fun hits(text: String, q: BigSearch.Query): List<Pair<Long, Long>> {
        val doc = Pieces(MemorySource(text.toByteArray()))
        val out = ArrayList<Pair<Long, Long>>()
        BigSearch(doc, utf8).run(q) { s, e, _ -> out += s to e; true }
        return out
    }

    @Test fun `finds every match, across the seams between reads, once each`() {
        val sb = StringBuilder()
        while (sb.length < 3 * BigSearch.CHUNK + 500) sb.append("....needle....")
        val text = sb.toString()
        val expect = Regex("needle").findAll(text).map { it.range.first.toLong() to it.range.last + 1L }.toList()
        assertEquals(expect, hits(text, BigSearch.Query("needle", matchCase = true)))
    }

    @Test fun `offsets are bytes, after multi-byte characters`() {
        assertEquals(listOf(7L to 10L), hits("ééé abc", BigSearch.Query("abc")))
    }

    @Test fun `case, whole word and regex groups`() {
        assertEquals(2, hits("Alex alex ALEXA", BigSearch.Query("alex", wholeWord = true)).size)
        assertEquals(1, hits("Alex alex", BigSearch.Query("alex", matchCase = true)).size)
        val doc = Pieces(MemorySource("id=42".toByteArray()))
        var repl = ""
        BigSearch(doc, utf8).run(BigSearch.Query("id=(\\d+)", regex = true)) { _, _, m ->
            repl = BigSearch.expand(m, "n:\$1", regex = true); true
        }
        assertEquals("n:42", repl)
    }
}
