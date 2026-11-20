package dev.niccc2007.filet.links

import dev.niccc2007.filet.browser.sortedBy
import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A link file sorts as what it opens, with folders first on. */
class LinkSortTest {
    private fun p(name: String) = VPath.of("local", "/storage/emulated/0/$name")
    private fun file(name: String) = VNode(p(name), isDir = false, size = 1, mtime = 0)
    private fun dir(name: String) = VNode(p(name), isDir = true, size = -1, mtime = 0)
    private val link = FiletLink(LinkKind.FOLDER, LinkReach.entries.first(), "Music")

    @Test fun `only a link file is one`() {
        assertTrue(LinkSort.isLinkFile(file("Music.ft_lnk")))
        assertTrue(LinkSort.isLinkFile(file("MUSIC.FT_LNK")))
        assertFalse(LinkSort.isLinkFile(file("Music.txt")))
        assertFalse(LinkSort.isLinkFile(dir("odd.ft_lnk")))
    }

    @Test fun `a link sorts as a folder only once its target is found and is one`() {
        assertTrue(LinkSort.sortsAsFolder(LinkView.Ok(link, dir("Music"), 3)))
        assertFalse(LinkSort.sortsAsFolder(LinkView.Ok(link.copy(kind = LinkKind.FILE), file("a.mp3"), null)))
        assertFalse(LinkSort.sortsAsFolder(LinkView.Missing(link, null)))
        assertFalse(LinkSort.sortsAsFolder(LinkView.Blank))
        assertFalse(LinkSort.sortsAsFolder(null))
    }

    @Test fun `with folders first, a folder link sits with the folders`() {
        val rows = listOf(file("a.txt"), file("Music.ft_lnk"), dir("Zed"), file("song.ft_lnk"))
        val folderLinks = setOf(p("Music.ft_lnk"))
        val spec = SortSpec(key = SortKey.NAME, foldersFirst = true)
        val out = rows.sortedBy(spec) { it.isDir || it.path in folderLinks }.map { it.name }
        assertEquals(listOf("Music.ft_lnk", "Zed", "a.txt", "song.ft_lnk"), out)
    }
}
