package dev.niccc2007.filet.links

import dev.niccc2007.filet.index.FakeIndex
import dev.niccc2007.filet.index.IndexRow
import dev.niccc2007.filet.index.ParsedQuery
import dev.niccc2007.filet.index.SearchRequest
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Reading, following and mending link files on a real folder. See [Links]. */
class LinksTest {

    private lateinit var tmp: File
    private lateinit var home: File
    private val index = Index()
    private lateinit var vfs: Vfs
    private lateinit var links: Links

    private fun vp(f: File) = VPath.of("local", f.absolutePath.replace(File.separatorChar, '/'))

    /** An index that knows what each test tells it. */
    private class Index : FakeIndex() {
        val byId = HashMap<Long, VPath>()
        val named = ArrayList<IndexRow>()
        override suspend fun pathFor(id: Long): VPath? = byId[id]
        override suspend fun idFor(path: VPath): Long? = byId.entries.firstOrNull { it.value == path }?.key
        override suspend fun candidates(req: SearchRequest, parsed: ParsedQuery): List<IndexRow> = named
        fun row(id: Long, name: String, dir: Boolean) =
            IndexRow(id, name, name.lowercase(), dir, 0, 0, null, 1, null, 0, 0, false)
    }

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-links-" + System.nanoTime())
        home = File(tmp, "home").apply { mkdirs() }
        vfs = Vfs(listOf(LocalProvider(listOf(tmp))))
        links = Links(vfs, index)
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private suspend fun linkFile(name: String, link: FiletLink?): VNode {
        val f = File(home, name)
        f.writeText(link?.let { LinkFormat.encode(it) } ?: "")
        return vfs.stat(vp(f))!!
    }

    private fun folder(rel: String, files: Int = 0): File =
        File(home, rel).apply { mkdirs(); repeat(files) { File(this, "f$it").writeText("x") } }

    @Test fun a_link_to_a_folder_opens_it_and_counts_what_is_in_it() = runTest {
        folder("Received", files = 3)
        val v = links.view(linkFile("Received.ft_lnk", FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "Received")))
        v as LinkView.Ok
        assertEquals("Received", v.target.name)
        assertTrue(v.target.isDir)
        assertEquals(3, v.count)
    }

    @Test fun a_link_to_a_file_carries_its_size() = runTest {
        File(folder("docs"), "tax.pdf").writeText("12345")
        val v = links.view(linkFile("tax.pdf.ft_lnk", FiletLink(LinkKind.FILE, LinkReach.INSIDE, "docs/tax.pdf")))
        v as LinkView.Ok
        assertEquals(5L, v.target.size)
        assertNull(v.count)
    }

    @Test fun an_empty_link_is_new() = runTest {
        assertEquals(LinkView.Blank, links.view(linkFile("New link.ft_lnk", null)))
    }

    @Test fun a_link_whose_target_is_gone_says_where_it_pointed() = runTest {
        val v = links.view(linkFile("Old.ft_lnk", FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "Scans")))
        v as LinkView.Missing
        assertEquals(vp(File(home, "Scans")), v.pointedAt)
    }

    @Test fun a_link_to_a_folder_does_not_open_a_file_of_that_name() = runTest {
        File(home, "Scans").writeText("not a folder")
        val v = links.view(linkFile("Scans.ft_lnk", FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "Scans")))
        assertTrue(v is LinkView.Missing)
    }

    @Test fun a_moved_target_is_found_by_its_id_and_the_link_rewrites_itself() = runTest {
        val now = folder("Archive/Scans 2026", files = 1)
        index.byId[7] = vp(now)
        val node = linkFile("Scans.ft_lnk", FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "Scans", id = 7))
        val v = links.view(node)
        v as LinkView.Ok
        assertEquals(vp(now), v.target.path)
        val written = LinkFormat.decode(File(home, "Scans.ft_lnk").readText()) as LinkText.Read
        assertEquals("Archive/Scans 2026", written.link.to)
        assertEquals(7L, written.link.id)
    }

    @Test fun mending_never_takes_a_link_past_its_reach() = runTest {
        val outside = File(tmp, "elsewhere/Scans").apply { mkdirs() }
        index.byId[7] = vp(outside)
        val v = links.view(linkFile("Scans.ft_lnk", FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "Scans", id = 7)))
        assertTrue("an inside link stays broken rather than reaching out", v is LinkView.Missing)
    }

    @Test fun find_it_looks_the_name_up_and_points_the_link_there() = runTest {
        val far = folder("a/b/Scans")
        index.byId[3] = vp(far)
        index.named += index.row(3, "Scans", dir = true)
        // A file of the same name is not what a folder link wants.
        File(folder("c"), "Scans").writeText("x")
        index.byId[4] = vp(File(home, "c/Scans"))
        index.named += index.row(4, "Scans", dir = false)
        val node = linkFile("Scans.ft_lnk", FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "Scans", was = vp(File(home, "Scans")).toString()))
        assertEquals(vp(far), links.find(node))
        val again = links.view(vfs.stat(node.path)!!)
        again as LinkView.Ok
        assertEquals(vp(far), again.target.path)
    }

    @Test fun find_it_says_so_when_nothing_fits() = runTest {
        val node = linkFile("Scans.ft_lnk", FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "Scans"))
        assertNull(links.find(node))
    }

    @Test fun pointing_a_new_link_is_seen_at_once() = runTest {
        folder("Music", files = 2)
        val node = linkFile("New link.ft_lnk", null)
        assertEquals(LinkView.Blank, links.view(node))
        val ch = links.changed.value
        links.write(node.path, LinkFormat.make(vp(home), vp(File(home, "Music")), true, LinkReach.INSIDE, null, null, 1)!!)
        assertTrue(links.changed.value > ch)
        val v = links.view(vfs.stat(node.path)!!)
        assertEquals(2, (v as LinkView.Ok).count)
    }

    @Test fun something_that_is_not_a_link_is_said_to_be_so() = runTest {
        val f = File(home, "odd.ft_lnk").apply { writeText("not json") }
        assertEquals(LinkView.Unreadable, links.view(vfs.stat(vp(f))!!))
    }
}
