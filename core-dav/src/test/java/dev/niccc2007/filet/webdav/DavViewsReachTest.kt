package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.Socket
import java.nio.file.Files

/** The flat views show what is shared, whatever the index behind them answers. */
class DavViewsReachTest {
    private val top: File = Files.createTempDirectory("filet views ").toFile()
    private val dir = File(top, "shared").apply { mkdirs() }
    private var server: WebDavServer? = null
    private val askedFor = ArrayList<VPath>()

    @After
    fun down() {
        server?.stop()
        top.deleteRecursively()
    }

    private fun path(f: File) = VPath.of(LocalProvider.SCHEME, f.path.replace('\\', '/'))
    private fun entry(f: File) = DavViews.Entry(path(f), f.name, f.length(), 1_000)

    /** An index that answers with the whole phone, as it did when this leaked. */
    private fun up(): WebDavServer {
        val inside = File(dir, "inside.jpg").apply { writeText("shared picture") }
        val outside = File(top, "private.jpg").apply { writeText("private picture") }
        // Beside the share, with a name that begins the same way.
        val beside = File(top, "shared too").apply { mkdirs() }.let { File(it, "beside.jpg").apply { writeText("private too") } }
        val nas = DavViews.Entry(VPath("smb", "/n1/nas.jpg"), "nas.jpg", 5, 1_000)
        return WebDavServer(
            Vfs(listOf(LocalProvider(rootDirs = emptyList()))), rootFor = { null }, onEvent = {},
            indexed = { root -> askedFor += root; listOf(entry(inside), entry(outside), entry(beside), nas) },
        ).also {
            it.preferredPort = 0
            it.shares = listOf(DavShare(1, "Test", customRoot = path(dir).toString(), views = true, idleMinutes = 0))
            it.start(1)
            server = it
        }
    }

    private fun ask(s: WebDavServer, line: String): Pair<Int, String> =
        Socket("127.0.0.1", s.port).use { k ->
            k.soTimeout = 10_000
            k.getOutputStream().apply { write("$line\r\nHost: x\r\nDepth: 1\r\nConnection: close\r\n\r\n".toByteArray()); flush() }
            val all = k.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
            all.split(' ')[1].toInt() to all.substringAfter("\r\n\r\n")
        }

    private fun view(s: WebDavServer) = "/a/${s.state().shares.first().code}/~Find/Images"

    @Test
    fun `a view lists the shared folder's files and no others`() {
        val s = up()
        val (code, body) = ask(s, "PROPFIND ${view(s)} HTTP/1.1")
        assertEquals(207, code)
        assertTrue(body.contains("inside.jpg"))
        for (name in listOf("private.jpg", "beside.jpg", "nas.jpg")) assertFalse(name, body.contains(name))
        assertEquals(listOf(path(dir)), askedFor.distinct())
    }

    @Test
    fun `a file from outside isn't given out by its name either`() {
        val s = up()
        assertEquals(200 to "shared picture", ask(s, "GET ${view(s)}/inside.jpg HTTP/1.1"))
        for (name in listOf("private.jpg", "beside.jpg", "nas.jpg")) assertEquals(name, 404, ask(s, "GET ${view(s)}/$name HTTP/1.1").first)
    }
}
