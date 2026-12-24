package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.HttpDigest
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket

/** What one Filet tells another of its files, and what it never does. */
class HiveTest {
    private var server: WebDavServer? = null

    @After
    fun down() { server?.stop() }

    private val root = VPath("local", "/storage/emulated/0")

    /** Answers with everything, inside the share or not: what is told is the server's to decide. */
    private class Everything : Hive.Source {
        val asked = ArrayList<String>()
        val rows = listOf(
            Hive.Row("/storage/emulated/0/Download/new \"song\".mp3", 5, 10, 20),
            Hive.Row("/storage/emulated/0/.secret/a.txt", 1, 1, 1),
            Hive.Row("/storage/emulated/0/Android/data/app/b.txt", 1, 1, 1),
            Hive.Row("/storage/emulated/01/c.txt", 1, 1, 1),
            Hive.Row("/storage/ABCD-1234/card.txt", 1, 1, 1),
        )
        override fun since(root: VPath, epoch: String?, since: Long, limit: Int): Hive.Page {
            asked += "since $epoch $since $limit"
            return Hive.Page("e1", 7, epoch != "e1", false, rows, listOf("/storage/emulated/0/old.txt", "/data/x"))
        }
        override fun find(root: VPath, words: List<String>, limit: Int): List<Hive.Row> { asked += "find $words $limit"; return rows }
        override fun await(epoch: String?, since: Long, ms: Long) { asked += "await $epoch $since $ms" }
    }

    private fun up(hive: Hive.Source?, customRoot: VPath = root, idle: Int = 0, user: String? = null, ha1: String? = null): WebDavServer =
        WebDavServer(Vfs(listOf(LocalProvider(rootDirs = emptyList()))), rootFor = { null }, onEvent = {}, hive = hive, identity = { FiletHello.Identity("i", "Phone", "phone") }).also {
            it.preferredPort = 0
            it.shares = listOf(DavShare(1, "Test", customRoot = customRoot.toString(), views = false, idleMinutes = idle, user = user, ha1 = ha1))
            it.start(1)
            server = it
        }

    private fun ask(s: WebDavServer, what: String, verb: String = "GET"): Pair<Int, String> =
        Socket("127.0.0.1", s.port).use { k ->
            k.soTimeout = 10_000
            k.getOutputStream().apply { write("$verb $what HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n".toByteArray()); flush() }
            val all = k.getInputStream().readBytes().toString(Charsets.UTF_8)
            all.split(' ')[1].toInt() to all.substringAfter("\r\n\r\n")
        }

    private val e1 = Hive.epochFor(root, "e1")
    private fun base(s: WebDavServer) = "/a/${s.state().shares.first().code}/~Hive"

    @Test
    fun `the list is what the share shows, and nothing hidden, closed or beside it`() {
        val hive = Everything()
        val s = up(hive)
        val (code, text) = ask(s, "${base(s)}/index?epoch=&since=0")
        assertEquals(200, code)
        for (never in listOf("secret", "b.txt", "c.txt", "card.txt", "/data/x", "storage/")) assertFalse(never, text.contains(never))
        val page = Hive.read(text.lineSequence())!!
        assertEquals(listOf(Hive.Row("Download/new \"song\".mp3", 5, 10, 20)), page.rows)
        assertEquals(listOf("old.txt"), page.gone)
        assertEquals(7L, page.cursor)
        assertTrue(page.full)
        assertFalse(Hive.read(ask(s, "${base(s)}/index?epoch=$e1&since=3&limit=9999999").second.lineSequence())!!.full)
        assertEquals("since e1 3 ${Hive.MOST}", hive.asked.last())
    }

    @Test
    fun `it is behind the code and the sign-in, can't be written to, and an older Filet says 404`() {
        val hive = Everything()
        val s = up(hive, user = "sam", ha1 = HttpDigest.ha1("sam", "secret"))
        assertEquals(403, ask(s, "/a/wrong/~Hive/index").first)
        assertEquals(401, ask(s, "${base(s)}/index").first)
        assertTrue(hive.asked.isEmpty())
        s.stop()
        val open = up(hive)
        for (verb in listOf("PUT", "DELETE", "MKCOL")) assertEquals(verb, 403, ask(open, "${base(open)}/index", verb).first)
        assertTrue(ask(open, "/.well-known/filet").second.contains("\"hive\":1"))
        open.stop()
        val none = up(null)
        assertEquals(404, ask(none, "${base(none)}/index").first)
        assertFalse(ask(none, "/.well-known/filet").second.contains("hive"))
    }

    @Test
    fun `a search is held to the share too, and a wait has an end and tells no names`() {
        val hive = Everything()
        val s = up(hive)
        val found = Hive.read(ask(s, "${base(s)}/find?q=new%20song").second.lineSequence())!!
        assertEquals(1, found.rows.size)
        assertEquals("find [new, song] ${Hive.MOST_FOUND}", hive.asked.last())
        assertEquals(400, ask(s, "${base(s)}/find?q=%20").first)
        val waited = ask(s, "${base(s)}/wait?epoch=$e1&since=5&ms=99999999").second
        assertTrue("await e1 5 ${Hive.MOST_WAIT_MS}" in hive.asked)
        assertFalse(waited.contains("mp3"))
        // The cursor it was asked with, not one past the file it doesn't name.
        val said = Hive.read(waited.lineSequence())!!
        assertEquals(5L, said.cursor)
        assertTrue(said.more)
        assertFalse(said.full)
    }

    @Test
    fun `a long answer is packed for whoever can unpack it, and says when it isn't everything`() {
        val many = object : Hive.Source {
            override fun since(root: VPath, epoch: String?, since: Long, limit: Int) = Hive.Page(
                "e", 400, true, false, (1..400).map { Hive.Row("/storage/emulated/0/DCIM/Camera/IMG_$it.jpg", 1, 2, 3) }, emptyList(), complete = false,
            )
            override fun find(root: VPath, words: List<String>, limit: Int) = emptyList<Hive.Row>()
            override fun await(epoch: String?, since: Long, ms: Long) = Unit
        }
        val s = up(many)
        val raw = Socket("127.0.0.1", s.port).use { k ->
            k.soTimeout = 10_000
            k.getOutputStream().apply { write("GET ${base(s)}/index HTTP/1.1\r\nHost: x\r\nAccept-Encoding: gzip\r\nConnection: close\r\n\r\n".toByteArray()); flush() }
            k.getInputStream().readBytes()
        }
        val cut = raw.toString(Charsets.ISO_8859_1).indexOf("\r\n\r\n")
        assertTrue(raw.toString(Charsets.ISO_8859_1).substring(0, cut).contains("Content-Encoding: gzip"))
        val text = java.util.zip.GZIPInputStream(raw.inputStream(cut + 4, raw.size - cut - 4)).readBytes().toString(Charsets.UTF_8)
        val page = Hive.read(text.lineSequence())!!
        assertEquals(400, page.rows.size)
        assertFalse(page.complete)
        assertEquals(page, Hive.read(ask(s, "${base(s)}/index").second.lineSequence()))
    }

    @Test
    fun `listening doesn't count as using the share`() {
        val s = up(Everything(), idle = 30)
        val was = s.state().shares.first().lastActivity
        Thread.sleep(30)
        ask(s, "${base(s)}/wait?epoch=$e1&since=7&ms=1")
        ask(s, "${base(s)}/index")
        assertEquals(was, s.state().shares.first().lastActivity)
    }

    @Test
    fun `what a device answers is not taken on trust`() {
        val lines = listOf("""{"v":1,"epoch":"e","cursor":2}""", """[1,2,3,"../up.txt"]""", """[1,2,3,"a/../b"]""", """[1,2,3,"/abs"]""", """[1,2,3,"a\\b"]""", "rubbish", "[]", "[5]", """[1,2,3,"fine/ü.txt"]""", """["x//y"]""", """["gone.txt"]""")
        val page = Hive.read(lines.asSequence())!!
        assertEquals(listOf("fine/ü.txt"), page.rows.map { it.path })
        assertEquals(listOf("gone.txt"), page.gone)
        assertNull(Hive.read(sequenceOf("<html>")))
        assertNull(Hive.read(sequenceOf("""{"v":2}""")))
        assertNull(Hive.read(emptySequence()))
    }

    @Test
    fun `a share that shows another folder is a list of its own`() {
        val hive = Everything()
        val s = up(hive, customRoot = VPath("local", "/storage/emulated/0/Download"))
        // Told by the share of the whole phone, before it was changed to one folder of it.
        assertTrue(Hive.read(ask(s, "${base(s)}/index?epoch=$e1&since=7").second.lineSequence())!!.full)
        assertEquals("since null 7 ${Hive.MOST}", hive.asked.last())
        assertEquals("e1", Hive.epochIn(root, e1))
        assertNull(Hive.epochIn(root, "e1"))
        assertNull(Hive.epochIn(root, null))
    }

    @Test
    fun `a share of a whole drive shows its files`() {
        assertEquals("a/b.txt", Hive.shown(VPath("local", "/"), "/a/b.txt"))
        assertEquals("Users/n/b.txt", Hive.shown(VPath("local", "/C:/"), "/C:/Users/n/b.txt"))
        assertNull(Hive.shown(VPath("local", "/a"), "/a"))
        assertNull(Hive.shown(VPath("local", "/a"), "/ab/c"))
    }
}
