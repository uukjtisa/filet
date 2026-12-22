package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.DrivePicture
import dev.niccc2007.filet.vfs.HttpDigest
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.Socket
import java.nio.file.Files

/** A video's picture is given out exactly where the video itself would be, and nowhere else. */
class DavPictureTest {
    private val top: File = Files.createTempDirectory("filet picture ").toFile()
    private val dir = File(top, "shared").apply { mkdirs() }
    private var server: WebDavServer? = null
    private val asked = ArrayList<String>()

    @After
    fun down() {
        server?.stop()
        top.deleteRecursively()
    }

    private fun up(pictures: Boolean = true, user: String? = null, ha1: String? = null): WebDavServer {
        File(dir, "a.mp4").writeText("the video")
        File(top, "outside.mp4").writeText("not shared")
        return WebDavServer(
            Vfs(listOf(LocalProvider(rootDirs = emptyList()))), rootFor = { null }, onEvent = {},
            pictures = if (pictures) { path, px -> asked += path.name; if (path.name == "a.mp4") "jpeg $px".toByteArray() else null } else null,
        ).also {
            it.preferredPort = 0
            val root = VPath.of(LocalProvider.SCHEME, dir.path.replace('\\', '/')).toString()
            it.shares = listOf(DavShare(1, "Test", customRoot = root, writable = false, views = false, idleMinutes = 0, user = user, ha1 = ha1))
            it.start(1)
            server = it
        }
    }

    private class Answer(val code: Int, val heads: String, val body: String)

    private fun ask(s: WebDavServer, line: String, vararg heads: String): Answer =
        Socket("127.0.0.1", s.port).use { k ->
            k.soTimeout = 10_000
            k.getOutputStream().apply {
                write((listOf(line, "Host: x", "Connection: close") + heads).joinToString("\r\n", postfix = "\r\n\r\n").toByteArray())
                flush()
            }
            val all = k.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
            val head = all.substringBefore("\r\n\r\n")
            Answer(head.split(' ')[1].toInt(), head, all.substringAfter("\r\n\r\n"))
        }

    private fun base(s: WebDavServer) = "/a/${s.state().shares.first().code}"
    private val want = "${DrivePicture.HEADER}: 320"

    @Test
    fun `the picture comes in place of the video, and says that it is one`() {
        val s = up()
        val a = ask(s, "GET ${base(s)}/a.mp4 HTTP/1.1", want)
        assertEquals(200, a.code)
        assertEquals("jpeg 320", a.body)
        assertTrue(a.heads.contains("${DrivePicture.HEADER}: ${DrivePicture.VERSION}"))
        assertEquals("the video", ask(s, "GET ${base(s)}/a.mp4 HTTP/1.1").body)
    }

    @Test
    fun `nothing outside the share is answered for, however it is asked`() {
        val s = up()
        for (path in listOf("/../outside.mp4", "/%2e%2e/outside.mp4", "/..%2foutside.mp4", "/a.mp4/../../outside.mp4")) {
            val a = ask(s, "GET ${base(s)}$path HTTP/1.1", want)
            assertTrue("$path gave ${a.code}", a.code in 400..499)
        }
        assertEquals(403, ask(s, "GET /a/wrongcode/a.mp4 HTTP/1.1", want).code)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `a share with a sign-in asks for it before the picture too`() {
        val s = up(user = "sam", ha1 = HttpDigest.ha1("sam", "secret"))
        assertEquals(401, ask(s, "GET ${base(s)}/a.mp4 HTTP/1.1", want).code)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `a missing file, a folder and a video with no picture are refused, never the video sent`() {
        val s = up()
        File(dir, "b.mp4").writeText("another video")
        assertEquals(404, ask(s, "GET ${base(s)}/none.mp4 HTTP/1.1", want).code)
        assertEquals(403, ask(s, "GET ${base(s)}/ HTTP/1.1", want).code)
        val none = ask(s, "GET ${base(s)}/b.mp4 HTTP/1.1", want)
        assertEquals(404, none.code)
        assertEquals("", none.body)
    }

    @Test
    fun `a listing offers pictures only where the host makes them`() {
        val yes = up()
        assertTrue(ask(yes, "PROPFIND ${base(yes)}/ HTTP/1.1", "Depth: 1").heads.contains(DrivePicture.HEADER))
        yes.stop()
        val no = up(pictures = false)
        assertTrue(!ask(no, "PROPFIND ${base(no)}/ HTTP/1.1", "Depth: 1").heads.contains(DrivePicture.HEADER))
    }

    @Test
    fun `the size asked for is held to what is sent`() {
        assertEquals(DrivePicture.MOST_PX, DrivePicture.asked("99999"))
        assertEquals(320, DrivePicture.asked(" 320 "))
        assertNull(DrivePicture.asked("-1"))
        assertNull(DrivePicture.asked("big"))
        assertNull(DrivePicture.asked(null))
    }
}
