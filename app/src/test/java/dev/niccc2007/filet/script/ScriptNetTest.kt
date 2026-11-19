package dev.niccc2007.filet.script

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure half of `net`: which addresses a script may reach, file names, and search results. */
class ScriptNetTest {

    @Test fun `only web addresses are reached`() {
        assertEquals("example.com", ScriptNet.checked("https://example.com/a?b=c").host)
        for (bad in listOf("ftp://example.com/x", "file:///etc/passwd", "content://media/1", "example.com", "https://")) {
            assertTrue(bad, runCatching { ScriptNet.checked(bad) }.isFailure)
        }
    }

    @Test fun `a download is named from the address when the server says nothing`() {
        assertEquals("report final.pdf", ScriptNet.nameFor("https://x.org/docs/report%20final.pdf", null))
        assertEquals("download", ScriptNet.nameFor("https://x.org/", null))
    }

    @Test fun `the server's name is taken, never as a path`() {
        assertEquals("passwd", ScriptNet.nameFor("https://x.org/a", "attachment; filename=\"../../etc/passwd\""))
        assertEquals("naïve.txt", ScriptNet.nameFor("https://x.org/a", "attachment; filename*=UTF-8''na%C3%AFve.txt"))
        assertEquals(null, ScriptNet.safeName("../"))
    }

    @Test fun `a reply past the cap is refused, not truncated`() {
        assertEquals(null, ScriptNet.readCapped(ByteArray(11).inputStream(), 10))
        assertEquals(10, ScriptNet.readCapped(ByteArray(10).inputStream(), 10)?.size)
    }

    private val page = """
        <div class="result results_links results_links_deep web-result ">
          <h2 class="result__title">
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fpage%3Fa%3D1%26b%3D2&amp;rut=abc">Example <b>Page</b></a>
          </h2>
          <a class="result__snippet" href="//duckduckgo.com/l/?uddg=x">An <b>example</b> &amp; more</a>
        </div>
        <div class="result result--ad">
          <h2><a rel="nofollow" class="result__a" href="https://duckduckgo.com/y.js?ad_domain=ads.example&amp;u3=x">Buy now</a></h2>
          <a class="result__snippet" href="#">An ad</a>
        </div>
        <div class="result">
          <h2><a rel="nofollow" class="result__a" href="https://direct.example/x">Direct</a></h2>
        </div>
    """.trimIndent()

    @Test fun `results are read off the page, ads left out`() {
        val hits = WebSearch.parse(page, 10)
        assertEquals(2, hits.size)
        assertEquals("Example Page", hits[0].title)
        assertEquals("https://example.com/page?a=1&b=2", hits[0].url)
        assertEquals("An example & more", hits[0].snippet)
        assertEquals("https://direct.example/x", hits[1].url)
        assertEquals("", hits[1].snippet)
    }

    @Test fun `no more results than asked for`() {
        assertEquals(1, WebSearch.parse(page, 1).size)
    }

    @Test fun `a refusal page is told from an empty one`() {
        assertTrue(WebSearch.refused("<div class=\"anomaly-modal__title\">"))
        assertEquals(false, WebSearch.refused(page))
    }

    @Test fun `the query is carried in the address`() {
        assertEquals("https://html.duckduckgo.com/html/?q=lua+string+patterns", WebSearch.url("lua string patterns"))
    }
}
