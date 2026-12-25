package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.Socket
import java.nio.file.Files

class DavTopTest {
    private val base: File = Files.createTempDirectory("filet several ").toFile()
    private val photos = File(base, "one/Camera").apply { mkdirs() }.also { File(it, "a.jpg").writeText("sea") }
    private val more = File(base, "two/camera").apply { mkdirs() }.also { File(it, "b.jpg").writeText("hills") }
    private val music = File(base, "Music").apply { mkdirs() }
    private var server: WebDavServer? = null

    init {
        File(base, "private.txt").writeText("mine")
    }

    @After
    fun down() {
        server?.stop()
        base.deleteRecursively()
    }

    private fun path(f: File) = VPath.of(LocalProvider.SCHEME, f.path.replace('\\', '/'))

    private fun up(vararg folders: File): String {
        val s = WebDavServer(Vfs(listOf(LocalProvider(rootDirs = emptyList()))), rootFor = { null }, onEvent = {}).also { server = it }
        s.preferredPort = 0
        s.shares = listOf(DavShare(1, "Phone", writable = true, views = false, idleMinutes = 0).withFolders(folders.map { path(it).toString() }))
        s.start(1)
        return "/a/" + s.state().shares.first().code
    }

    private fun ask(line: String, extra: String = "", body: String = ""): Pair<Int, String> = Socket("127.0.0.1", server!!.port).use { k ->
        k.soTimeout = 10_000
        k.getOutputStream().apply {
            write("$line HTTP/1.1\r\nHost: x\r\nDepth: 1\r\nContent-Length: ${body.length}\r\n${extra}Connection: close\r\n\r\n$body".toByteArray())
            flush()
        }
        val all = k.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
        all.split(' ')[1].toInt() to all.substringAfter("\r\n\r\n")
    }

    @Test
    fun `several folders stand beside each other by name, and nothing else is there`() {
        val at = up(photos, more, music)
        val (code, xml) = ask("PROPFIND $at/")
        assertEquals(207, code)
        assertTrue(xml.contains("$at/Camera/") && xml.contains("$at/camera%20%282%29/") && xml.contains("$at/Music/"))
        assertFalse(xml.contains("private"))
        assertEquals(200 to "sea", ask("GET $at/Camera/a.jpg"))
        assertEquals(200 to "hills", ask("GET $at/camera%20(2)/b.jpg"))
        assertEquals(404, ask("GET $at/private.txt").first)
        assertEquals(404, ask("PROPFIND $at/one").first)
    }

    @Test
    fun `files are written and moved between them, and the folders themselves are nobody else's to change`() {
        val at = up(photos, music)
        assertEquals(201, ask("PUT $at/Music/s.txt", body = "la").first)
        assertEquals("la", File(music, "s.txt").readText())
        assertEquals(201, ask("MOVE $at/Camera/a.jpg", "Destination: http://x$at/Music/c.jpg\r\n").first)
        assertEquals("sea", File(music, "c.jpg").readText())
        for (line in listOf("DELETE $at/Music", "DELETE $at/", "PUT $at/new.txt", "MKCOL $at/New", "LOCK $at/new.txt", "PUT $at/Music")) assertEquals(line, 403, ask(line).first)
        assertEquals(403, ask("MOVE $at/Music", "Destination: http://x$at/Camera/m\r\n").first)
        assertEquals(403, ask("MOVE $at/Music/c.jpg", "Destination: http://x$at/c.jpg\r\n").first)
        assertEquals(403, ask("COPY $at/Music/c.jpg", "Destination: http://x$at/Camera\r\n").first)
        assertEquals(201, ask("COPY $at/Music", "Destination: http://x$at/Camera/Songs\r\n").first)
        assertTrue(music.isDirectory && File(music, "c.jpg").exists() && photos.isDirectory)
    }

    @Test
    fun `one folder is the share's top, as it always was`() {
        val at = up(photos)
        assertEquals(200 to "sea", ask("GET $at/a.jpg"))
        assertEquals(201, ask("PUT $at/new.txt", body = "x").first)
        // The folder itself stays, and nothing is written beside it.
        val before = photos.parentFile!!.list()!!.toSet()
        for (line in listOf("DELETE $at/", "DELETE $at", "PUT $at/")) assertEquals(line, 403, ask(line, body = "").first)
        assertEquals(403, ask("MOVE $at/", "Destination: http://x$at/b\r\n").first)
        assertEquals(before, photos.parentFile!!.list()!!.toSet())
        assertEquals(path(photos), DavTop.of(listOf(path(photos)))!!.key)
        assertNull(DavTop.of(emptyList()))
    }

    @Test
    fun `a shared folder inside another isn't taken away with what holds it`() {
        val inner = File(music, "Albums/Live").apply { mkdirs() }.also { File(it, "x.mp3").writeText("x") }
        val at = up(music, inner)
        for (line in listOf("DELETE $at/Music/Albums", "DELETE $at/Music/albums/live")) assertEquals(line, 403, ask(line).first)
        assertEquals(403, ask("MOVE $at/Music/Albums", "Destination: http://x$at/Music/Old\r\n").first)
        assertEquals(204, ask("DELETE $at/Live/x.mp3").first)
        assertTrue(inner.isDirectory)
    }

    @Test
    fun `a file isn't moved onto the folder it is in`() {
        val at = up(photos)
        File(photos, "trip").mkdirs()
        File(photos, "trip/f.txt").writeText("f")
        for (verb in listOf("MOVE", "COPY")) assertEquals(409, ask("$verb $at/trip/f.txt", "Destination: http://x$at/trip\r\n").first)
        assertEquals("f", File(photos, "trip/f.txt").readText())
    }

    @Test
    fun `a folder that can't be read shares nothing, and never the whole phone`() {
        val s = WebDavServer(Vfs(listOf(LocalProvider(rootDirs = emptyList()))), rootFor = { path(base) }, onEvent = {}).also { server = it }
        s.preferredPort = 0
        s.shares = listOf(DavShare(1, "Phone", scope = DavScope.WHOLE_PHONE, customRoot = "no address"))
        s.start(1)
        val live = s.state().shares.single()
        if (live.running) assertEquals(404, ask("GET /a/${live.code}/private.txt").first)
        assertEquals(listOf("local:///b"), DavShare(1, "x", others = listOf("local:///b")).folders)
    }

    @Test
    fun `a device's list names a file by the folder it is in, and says nothing of the rest`() {
        val top = DavTop.of(listOf(VPath("local", "/s/DCIM"), VPath("local", "/s/Docs")))!!
        assertEquals("DCIM/x/a.jpg", top.shown("/s/DCIM/x/a.jpg"))
        assertEquals("Docs/b.pdf", top.shown("/s/Docs/b.pdf"))
        assertNull(top.shown("/s/c.txt"))
        assertNull(top.shown("/s/Docs/.hidden"))
        assertEquals(VPath("local", "/s/Docs/b.pdf"), top.at("Docs/b.pdf"))
        assertTrue(top.key != DavTop.of(listOf(VPath("local", "/s/DCIM"), VPath("local", "/s/Music")))!!.key)
    }

    @Test
    fun `the folders are kept, and a Filet from before still finds the first`() {
        val s = DavShare(3, "x", code = "bcd").withFolders(listOf("local:///a", "local:///b", "local:///a"))
        assertEquals(listOf("local:///a", "local:///b"), s.folders)
        assertEquals("2 folders", s.rootLabel)
        val raw = DavShares.encode(listOf(s))
        assertEquals(s, DavShares.decode(raw).single())
        assertTrue(raw.contains("\"root\":\"local:\\/\\/\\/a\"") || raw.contains("\"root\":\"local:///a\""))
        assertTrue(DavShares.needsRestart(s, s.withFolders(listOf("local:///a"))))
        assertEquals(emptyList<String>(), s.withFolders(emptyList()).folders)
    }
}
