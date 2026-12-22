package dev.niccc2007.filet.readers.page

import dev.niccc2007.filet.readers.page.ReaderOrigin.Ask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every request here is one a stranger's document could make by itself. Each test says where it lands. */
class ReaderOriginTest {

    private val o = ReaderOrigin()
    private val base = o.documentUrl.removeSuffix("document")
    private val files = setOf("filet-word.html", "silurus/docx.mjs")
    private fun ask(url: String, headers: Map<String, String> = emptyMap(), method: String = "GET") = o.ask(method, url, headers, files)
    private val keyed = mapOf(ReaderOrigin.KEY_HEADER to o.key)

    @Test fun `the engine's files, the document and a keyed report are answered`() {
        assertEquals(Ask.Engine("silurus/docx.mjs"), ask(o.engineUrl("silurus/docx.mjs")))
        assertEquals(Ask.Document(null, null), ask(o.documentUrl))
        assertEquals(Ask.Say("""{"is":"shown"}"""), ask(base + "say?v=%7B%22is%22%3A%22shown%22%7D", keyed))
        // Header names have no case on the web.
        assertEquals(Ask.Say("1"), ask(base + "say?v=1", mapOf(ReaderOrigin.KEY_HEADER.lowercase() to o.key)))
    }

    @Test fun `a book can't fake a report`() {
        // What <img src>, url() in a stylesheet or a font can do: ask for the address, without the header.
        assertEquals(Ask.No, ask(base + "say?v=%7B%22is%22%3A%22link%22%7D"))
        assertEquals(Ask.No, ask(base + "say?v=1&key=" + o.key))
        assertEquals(Ask.No, ask(base + "say?v=1", mapOf(ReaderOrigin.KEY_HEADER to "")))
        assertEquals(Ask.No, ask(base + "say?v=1", mapOf(ReaderOrigin.KEY_HEADER to o.key.dropLast(1))))
        assertEquals(Ask.No, ask(base + "say?v=1", mapOf(ReaderOrigin.KEY_HEADER to ReaderOrigin().key)))
        assertFalse(o.key in o.documentUrl || o.key in o.engineUrl("filet-word.html"))
    }

    @Test fun `each opening has its own address and key`() {
        val p = ReaderOrigin()
        assertNotEquals(o.host, p.host)
        assertNotEquals(o.key, p.key)
        assertTrue(o.key.length >= 32 && o.host.endsWith(".filet.invalid"))
        assertEquals(Ask.No, ask(p.documentUrl))
    }

    @Test fun `nothing else on the phone or the network has an address here`() {
        for (url in listOf(
            "http://${o.host}/document", "https://${o.host}.evil.example/document", "https://evil.example/https://${o.host}/document",
            "https://${o.host}:443/document", "https://x@${o.host}/document", "file:///sdcard/a.txt", "content://media/1", "https://example.com/",
            base, base + "document/", base + "document%2f..", base + "../document", base + "Document", base + "storage/emulated/0/a.txt",
            base + "engine/", base + "engine/../document", base + "engine/silurus%2fdocx.mjs", base + "engine//silurus/docx.mjs",
            base + "engine/PINS.json", base + "engine/filet-word.html/", base + "say", "",
        )) assertEquals(url, Ask.No, ask(url, keyed))
        for (m in listOf("POST", "PUT", "HEAD", "OPTIONS")) assertEquals(m, Ask.No, ask(o.documentUrl, method = m))
    }

    @Test fun `ranges of the document`() {
        fun r(v: String) = ask(o.documentUrl, mapOf("range" to v))
        assertEquals(Ask.Document(0, 99), r("bytes=0-99"))
        assertEquals(Ask.Document(500, null), r("bytes=500-"))
        // Several ranges, or a last-so-many-bytes: the whole file, which the web allows.
        assertEquals(Ask.Document(null, null), r("bytes=0-1,5-6"))
        assertEquals(Ask.Document(null, null), r("bytes=-500"))
        assertEquals(Ask.No, r("bytes=9-3"))
        assertEquals(Ask.Document(null, null), r("bytes=99999999999999999999-"))
    }

    @Test fun `reports that are broken or too long are not taken`() {
        for (q in listOf("v=%", "v=%2", "v=%zz", "w=1", "", "v=\u00e9")) assertEquals(q, Ask.No, ask(base + "say?" + q, keyed))
        assertEquals(Ask.No, ask(base + "say?v=" + "a".repeat(ReaderOrigin.MOST_REPORT), keyed))
    }

    @Test fun `the policy lets nothing out and no script of the book's in`() {
        val p = ReaderOrigin.POLICY.split("; ").associate { it.substringBefore(' ') to it.substringAfter(' ').split(' ') }
        assertEquals(listOf("'none'"), p["default-src"])
        assertEquals(listOf("'self'", "'wasm-unsafe-eval'"), p["script-src"])
        for (d in listOf("object-src", "base-uri", "form-action")) assertEquals(d, listOf("'none'"), p[d])
        for ((d, from) in p) for (s in from) assertTrue("$d $s", s in setOf("'none'", "'self'", "'wasm-unsafe-eval'", "'unsafe-inline'", "blob:", "data:"))
        assertEquals(listOf("style-src"), p.filterValues { "'unsafe-inline'" in it }.keys.toList())
    }
}
