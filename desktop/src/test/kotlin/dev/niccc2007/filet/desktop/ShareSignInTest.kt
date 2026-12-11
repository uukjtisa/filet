package dev.niccc2007.filet.desktop

import dev.niccc2007.filet.vfs.HttpDigest
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import dev.niccc2007.filet.webdav.DavShare
import dev.niccc2007.filet.webdav.WebDavServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.Socket
import java.nio.file.Files

/**
 * A share with a sign-in, against the real server, request by request: what is asked, what is
 * let through, and what is never asked for.
 */
class ShareSignInTest {

    private lateinit var dir: File
    private lateinit var server: WebDavServer

    @Before
    fun up() {
        dir = Files.createTempDirectory("filet signin ").toFile()
        File(dir, "hello.txt").writeText("hello")
        server = WebDavServer(
            vfs = Vfs(listOf(LocalProvider(rootDirs = emptyList()))),
            rootFor = { null },
            onEvent = {},
        )
        server.preferredPort = 0
        val root = HostService.folderVPath(dir.path).toString()
        server.shares = listOf(
            DavShare(1, "Locked", customRoot = root, code = "lock1", views = false, idleMinutes = 0, user = "sam", ha1 = HttpDigest.ha1("sam", "pw1")),
            DavShare(2, "Open", customRoot = root, code = "open1", views = false, idleMinutes = 0),
        )
        server.start(1)
        server.start(2)
    }

    @After
    fun down() {
        server.stop()
        dir.deleteRecursively()
    }

    @Test
    fun `a share with a sign-in asks for Digest, and lets the right answer through`() {
        val (code, head) = call("PROPFIND", "/a/lock1/", mapOf("Depth" to "1"))
        assertEquals(401, code)
        val asked = head.lines().first { it.startsWith("WWW-Authenticate:", ignoreCase = true) }.substringAfter(':').trim()
        val challenge = HttpDigest.parse(asked)!!
        assertEquals("Filet", challenge["realm"])
        assertEquals("auth", challenge["qop"])

        val good = HttpDigest.answer("PROPFIND", "/a/lock1/", "sam", "pw1", challenge, 1, "abcd")
        assertEquals(207, call("PROPFIND", "/a/lock1/", mapOf("Depth" to "1", "Authorization" to good)).first)
        val get = HttpDigest.answer("GET", "/a/lock1/hello.txt", "sam", "pw1", challenge, 2, "abce")
        assertEquals(200, call("GET", "/a/lock1/hello.txt", mapOf("Authorization" to get)).first)

        val wrong = HttpDigest.answer("PROPFIND", "/a/lock1/", "sam", "nope", challenge, 3, "abcf")
        assertEquals(401, call("PROPFIND", "/a/lock1/", mapOf("Depth" to "1", "Authorization" to wrong)).first)
        // An answer for one file does not open another.
        assertEquals(401, call("GET", "/a/lock1/other.txt", mapOf("Authorization" to get)).first)
    }

    @Test
    fun `a right answer to another server's nonce is asked again as stale, not refused`() {
        val foreign = mapOf("realm" to "Filet", "qop" to "auth", "nonce" to HttpDigest.nonce(ByteArray(32), 1L))
        val answer = HttpDigest.answer("PROPFIND", "/a/lock1/", "sam", "pw1", foreign, 1, "abcd")
        val (code, head) = call("PROPFIND", "/a/lock1/", mapOf("Depth" to "0", "Authorization" to answer))
        assertEquals(401, code)
        assertTrue(head.contains("stale=true"))
    }

    @Test
    fun `the code still comes first, and what Windows asks before signing in is never challenged`() {
        assertEquals(403, call("PROPFIND", "/a/wrong/", mapOf("Depth" to "0")).first)
        assertEquals(200, call("OPTIONS", "/").first)
        // The hello (404 here: a server with no device name has nothing to say) is never a 401.
        assertTrue(call("GET", "/.well-known/filet").first != 401)
        // A share without a sign-in is as it was.
        val (open, head) = call("PROPFIND", "/a/open1/", mapOf("Depth" to "0"))
        assertEquals(207, open)
        assertFalse(head.contains("WWW-Authenticate", ignoreCase = true))
    }

    /** One request on its own connection: the status and the head. */
    private fun call(method: String, target: String, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
        Socket("127.0.0.1", server.port).use { s ->
            s.soTimeout = 10_000
            val head = StringBuilder("$method $target HTTP/1.1\r\nHost: 127.0.0.1\r\nUser-Agent: Filet\r\nConnection: close\r\n")
            headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
            head.append("\r\n")
            s.getOutputStream().apply { write(head.toString().toByteArray()); flush() }
            val text = s.getInputStream().readBytes().toString(Charsets.UTF_8)
            return text.substringAfter(' ').substringBefore(' ').toInt() to text.substringBefore("\r\n\r\n")
        }
    }
}
