package dev.niccc2007.filet.desktop.index

import dev.niccc2007.filet.desktop.HostService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class IndexKeeperTest {
    @get:Rule val tmp = TemporaryFolder()
    private val made = ArrayList<IndexKeeper>()
    private val files by lazy { tmp.newFolder("shared") }
    private val root by lazy { HostService.folderVPath(files.path) }
    @Volatile private var who = WhoIndexes.OWN
    private var roots = { listOf(root.path) }

    @After fun end() = made.forEach { it.close() }

    private fun keeper(explorer: IndexSource = object : IndexSource { override fun ask(ask: Ask): Page? = null }) =
        IndexKeeper(File(tmp.root, "index"), { roots() }, { who }, explorer, pauseMs = 0, drivesMs = 300).also(made::add)

    private fun file(name: String, text: String = "x") = File(files, name).apply { parentFile.mkdirs(); writeText(text) }

    private fun IndexKeeper.held(): Set<String> = since(root, null, 0, 5_000).rows.filter { it.size >= 0 }.map { it.path.removePrefix(root.path + "/") }.toSet()

    private fun until(what: String, ms: Long = 15_000, yes: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (!yes()) { assertTrue("still not: $what", System.nanoTime() < end); Thread.sleep(50) }
    }

    @Test fun `the shared folder is read when first asked, and Windows tells of the rest`() {
        file("a.jpg"); file("deep/er/b.pdf"); file("tool.dll"); file("node_modules/c.png")
        val k = keeper()
        assertFalse("nothing before anybody asks", File(tmp.root, "index").exists())
        until("read") { k.held() == setOf("a.jpg", "deep/er/b.pdf") }
        assertEquals("search finds what the list leaves out", listOf("tool.dll"), k.find(root, listOf("TOOL"), 9).map { it.path.substringAfterLast('/') })
        assertEquals("folders are found, and listed with something in them", setOf("deep", "deep/er"), k.since(root, null, 0, 99).rows.filter { it.size < 0 }.map { it.path.removePrefix(root.path + "/") }.toSet())
        assertEquals(HiveList.FOLDER, k.find(root, listOf("node_mod"), 9).single().size)
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        file("new.mp4"); File(files, "a.jpg").delete()
        until("told") { k.held() == setOf("new.mp4", "deep/er/b.pdf") }
        assertEquals(1, k.find(root, listOf("new"), 9).size)
        assertEquals("gone is not found", 0, k.find(root, listOf("a.jpg"), 9).size)
        // A folder moved in and one moved out are told of by the folder alone.
        val elsewhere = tmp.newFolder("elsewhere").let { File(it, "album").apply { mkdirs(); File(this, "s.mp3").writeText("x") } }
        assertTrue(elsewhere.renameTo(File(files, "album")))
        assertTrue(File(files, "deep").renameTo(File(tmp.root, "taken")))
        until("folders") { k.held() == setOf("new.mp4", "album/s.mp3") }
    }

    @Test fun `with Filet Explorer it is asked, page by page, and held to the share`() {
        val all = (1..2_500).map { file("p/$it.jpg"); Known(File(files, "p/$it.jpg").path, 1, 1_600_000_000, 1_600_000_000, folder = false) }
        val asks = java.util.Collections.synchronizedList(ArrayList<Ask>())
        val k = keeper(object : IndexSource {
            override fun ask(ask: Ask): Page? {
                asks += ask
                val more = if (ask.words.isEmpty()) all else listOf(all[4], Known("C:\\elsewhere\\5.jpg", 1, 1, 1, false), Known(File(files, "p/like.jpg").path, 1, 1, 1, false))
                return Page(more.size.toLong(), false, more.drop(ask.skip).take(ask.limit))
            }
        })
        who = WhoIndexes.EXPLORER
        until("asked") { k.held().size == 2_500 }
        assertTrue(asks.all { it.under == files.path })
        assertEquals("only what isn't in a left out place is asked for without them", setOf(!Noise.on("/", root.path + "/x")), asks.filter { it.words.isEmpty() }.map { it.quiet }.toSet())
        assertEquals("p/5.jpg", k.find(root, listOf("5"), 9).single().path.removePrefix(root.path + "/"))
        assertFalse("its names are not kept twice", File(tmp.root, "index/${OwnNames.NAME}").exists())
    }

    @Test fun `a service that isn't ready loses nothing that was known`() {
        file("a.jpg")
        val k = keeper()
        until("read") { k.held().size == 1 }
        who = WhoIndexes.EXPLORER
        k.changed()
        Thread.sleep(500)
        assertEquals(1, k.held().size)
        who = WhoIndexes.EXPLORER_STOPPED
        assertEquals("the kept list answers", 1, k.find(root, listOf("a"), 9).size)
    }

    @Test fun `deleted it stays empty until it is turned on, and a folder no longer shared leaves it`() {
        file("a.jpg"); file("in/b.jpg")
        val k = keeper()
        until("read") { k.held().size == 2 }
        roots = { listOf(root.path + "/in") }
        k.changed()
        until("shared no more") { k.held() == setOf("in/b.jpg") }
        who = WhoIndexes.OFF
        k.delete()
        until("empty") { k.held().isEmpty() }
        assertEquals(0, k.find(root, listOf("b"), 9).size)
        who = WhoIndexes.OWN
        k.changed()
        until("on again") { k.held() == setOf("in/b.jpg") }
    }

    private fun hide(f: File, yes: Boolean) = java.nio.file.Files.setAttribute(f.toPath(), "dos:hidden", yes)

    @Test fun `nothing in a hidden folder is told of, whenever it was hidden`() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        file("seen/a.jpg"); file("private/b.jpg"); file("later/deep/c.jpg")
        hide(File(files, "private"), true)
        val k = keeper()
        until("read") { k.held() == setOf("seen/a.jpg", "later/deep/c.jpg") }
        file("private/new.jpg"); file("private/deeper/d.jpg"); file("seen/new.jpg")
        until("told") { "seen/new.jpg" in k.held() }
        assertEquals(setOf("seen/a.jpg", "seen/new.jpg", "later/deep/c.jpg"), k.held())
        assertEquals(emptyList<String>(), k.find(root, listOf("d.jpg"), 9).map { it.path })
        hide(File(files, "later"), true)
        until("hidden now") { k.held() == setOf("seen/a.jpg", "seen/new.jpg") }
        assertEquals("not by search either", 0, k.find(root, listOf("c.jpg"), 9).size)
    }

    @Test fun `a folder that comes back is read and followed again`() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val stick = File(tmp.root, "stick")
        file("a.jpg")
        roots = { listOf(root.path, HostService.folderVPath(stick.path).path) }
        val there = HostService.folderVPath(stick.path)
        val k = keeper()
        fun held() = k.since(there, null, 0, 99).rows.filter { it.size >= 0 }.map { it.path.substringAfterLast('/') }.toSet()
        until("read") { k.held() == setOf("a.jpg") }
        assertEquals(emptySet<String>(), held())
        stick.mkdirs(); File(stick, "b.jpg").writeText("x")
        until("back") { held() == setOf("b.jpg") }
        File(stick, "c.jpg").writeText("x")
        until("followed") { held() == setOf("b.jpg", "c.jpg") }
    }

    @Test fun `a folder shared out of a place the outer share leaves out has its files`() {
        file("a.jpg"); file("node_modules/lib/b.jpg"); file("node_modules/other/c.jpg")
        roots = { listOf(root.path, root.path + "/node_modules/lib") }
        val k = keeper()
        until("read") { k.held() == setOf("a.jpg", "node_modules/lib/b.jpg") }
        file("node_modules/lib/d.jpg"); file("node_modules/other/e.jpg"); file("f.jpg")
        until("told") { "f.jpg" in k.held() && "node_modules/lib/d.jpg" in k.held() }
        assertFalse("node_modules/other/e.jpg" in k.held())
    }

    @Test fun `a page that fails once doesn't throw the reading away`() {
        file("p/1.jpg")
        var fails = 2
        val k = keeper(object : IndexSource {
            override fun ask(ask: Ask): Page? = if (fails-- > 0) null else Page(1, false, listOf(Known(File(files, "p/1.jpg").path, 1, 1_600_000_000, 1_600_000_000, false)).drop(ask.skip))
        })
        who = WhoIndexes.EXPLORER
        until("read") { k.held() == setOf("p/1.jpg") }
    }

    @Test fun `a folder inside another is read once`() {
        assertEquals("apart from it, twice is right", listOf("/D:/", "/D:/x/y"), IndexKeeper.outermost(listOf("/D:/", "/D:/x/y", "/D:/z")) { _, i -> i == "/D:/x/y" })
        assertEquals(listOf("/D:/a", "/E:"), IndexKeeper.outermost(listOf("/D:/a", "/D:/a/b", "/E:", "/D:/a")))
    }
}
