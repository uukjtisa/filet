package dev.niccc2007.filet.portal

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

/**
 * The upload and read shapes that are not a form POST and a GET, against a local server that
 * answers as each host does: filebin.net's raw body into a new bin and its notice before a file,
 * and temp.sh's file given only to a POST, its page to a GET.
 */
class PortalHttpTest {
    private lateinit var server: HttpServer
    private val file = ByteArray(5_000) { (it * 7).toByte() }
    private val seen = Collections.synchronizedList(ArrayList<String>())

    private fun base() = "http://127.0.0.1:${server.address.port}"

    private fun reply(x: HttpExchange, code: Int, type: String, body: ByteArray, headers: Map<String, String> = emptyMap()) {
        x.requestBody.use { it.readBytes() }
        x.responseHeaders.add("Content-Type", type)
        headers.forEach { (k, v) -> x.responseHeaders.add(k, v) }
        x.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
        x.responseBody.use { it.write(body) }
    }

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
    }

    @After
    fun stop() {
        server.stop(0)
    }

    @Test
    fun `a raw upload is the file alone, posted to its own name in a new bin`() {
        val got = AtomicReference<ByteArray>()
        val path = AtomicReference<String>()
        val type = AtomicReference<String>()
        server.createContext("/") { x ->
            path.set(x.requestURI.rawPath)
            type.set(x.requestHeaders.getFirst("Content-Type"))
            got.set(x.requestBody.use { it.readBytes() })
            val answer = """{"bin":{"id":"x"},"file":{"filename":"p.bin"}}""".toByteArray()
            x.responseHeaders.add("Content-Type", "application/json")
            x.sendResponseHeaders(201, answer.size.toLong())
            x.responseBody.use { it.write(answer) }
        }
        val req = PortalHost.Upload("${base()}/{bin}/{name}", emptyList(), "", PortalHost.Body.RAW)
        val text = runBlocking { PortalHttp.upload(req, "p.bin", file.size.toLong()) { it.write(file) } }
        // No form around it: the body is the piece's own bytes.
        assertArrayEquals(file, got.get())
        assertEquals("application/octet-stream", type.get())
        assertTrue(path.get(), Regex("/[a-z0-9]{20}/p\\.bin").matches(path.get()))
        assertTrue(text, "\"bin\"" in text)
    }

    @Test
    fun `a raw upload's address keeps each part in its own place, and no two bins are the same`() {
        assertEquals(
            "https://filebin.net/bin1/a%20b%2F..%2Fc.bin",
            PortalHttp.rawTarget("https://filebin.net/{bin}/{name}", "a b/../c.bin", "bin1"),
        )
        val bins = List(50) { PortalHttp.newBin() }
        assertTrue(bins.all { Regex("[a-z0-9]{20}").matches(it) })
        assertEquals(bins.size, bins.toSet().size)
        assertNotEquals(PortalHttp.newBin(), PortalHttp.newBin())
    }

    @Test
    fun `temp dot sh's file is read by a POST, where a GET would get its page`() {
        server.createContext("/f/p.bin") { x ->
            seen += x.requestMethod
            if (x.requestMethod == "POST") reply(x, 200, "application/octet-stream", file)
            else reply(x, 200, "text/html", "<!DOCTYPE html><title>temp.sh</title>".toByteArray())
        }
        val conn = PortalHttp.answered("${base()}/f/p.bin", 5_000, 5_000, host = PortalHost.TEMPSH)
        assertEquals(200, conn.responseCode)
        assertArrayEquals(file, conn.inputStream.use { it.readBytes() })
        assertEquals(listOf("POST"), seen.toList())
        // The same address read as every other host is read: the page.
        val plain = PortalHttp.answered("${base()}/f/p.bin", 5_000, 5_000, host = PortalHost.CURLBY)
        assertEquals("text/html", plain.contentType)
        plain.disconnect()
    }

    @Test
    fun `filebin's notice is passed once with its cookie, which the next read sends at once`() {
        val cookie = "verified=" + PortalHttp.newBin()
        server.createContext("/bin/p.bin") { x ->
            val sent = x.requestHeaders.getFirst("Cookie")
            seen += "${x.requestMethod} ${sent ?: "-"} ${x.requestHeaders.getFirst("Range") ?: "-"}"
            if (sent == cookie) {
                reply(x, 206, "application/octet-stream", file.copyOf(16), mapOf("Content-Range" to "bytes 0-15/${file.size}"))
            } else {
                reply(x, 200, "text/html; charset=utf-8", "<html>Please read</html>".toByteArray(), mapOf("Set-Cookie" to "$cookie; Path=/; Max-Age=600"))
            }
        }
        val range = mapOf("Range" to "bytes=0-15")
        val first = PortalHttp.answered("${base()}/bin/p.bin", 5_000, 5_000, range, host = PortalHost.FILEBIN)
        assertEquals(206, first.responseCode)
        assertArrayEquals(file.copyOf(16), first.inputStream.use { it.readBytes() })
        // The notice, then the file with the cookie and the range both.
        assertEquals(2, seen.size)
        assertEquals("GET $cookie bytes=0-15", seen[1])

        val again = PortalHttp.answered("${base()}/bin/p.bin", 5_000, 5_000, range, host = PortalHost.FILEBIN)
        assertEquals(206, again.responseCode)
        again.disconnect()
        assertEquals(3, seen.size)
        assertEquals("GET $cookie bytes=0-15", seen[2])
    }

    @Test
    fun `only a page that sets a cookie is a notice, and a file that sets one is the file`() {
        val sets = mapOf<String?, List<String>>("Set-Cookie" to listOf("verified=2024-05-24; Path=/", "b=2; HttpOnly"))
        assertEquals("verified=2024-05-24; b=2", PortalHttp.noticeCookie(200, "text/html; charset=utf-8", sets))
        assertEquals("verified=2024-05-24; b=2", PortalHttp.noticeCookie(200, "text/html", mapOf("set-cookie" to sets.values.first())))
        assertNull(PortalHttp.noticeCookie(200, "application/octet-stream", sets))
        assertNull(PortalHttp.noticeCookie(206, "text/html", sets))
        assertNull(PortalHttp.noticeCookie(302, "text/html", sets))
        assertNull(PortalHttp.noticeCookie(200, "text/html", mapOf(null to listOf("HTTP/1.1 200 OK"))))
        assertNull(PortalHttp.noticeCookie(200, null, sets))
    }
}
