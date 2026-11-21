package dev.niccc2007.filet.links

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The link details dialogue's decisions, and what the link file says. See [LinkForm], [LinkFormat]. */
class LinkFormTest {

    private fun local(p: String) = VPath.of("local", p)
    private val top = local("/storage/emulated/0")
    private fun dir(p: String) = VNode(local(p), isDir = true, size = -1, mtime = 0)
    private fun file(p: String) = VNode(local(p), isDir = false, size = 10, mtime = 0)

    // ── the file: comments and Shown as ──

    @Test fun a_written_link_says_what_its_lines_mean_and_reads_back() {
        val link = FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "Filet/Received", made = 5, shown = "Inbox")
        val text = LinkFormat.encode(link)
        assertTrue(text.startsWith("// A Filet link."))
        assertTrue(text.lines().any { it.startsWith("// shown") })
        assertEquals(LinkText.Read(link), LinkFormat.decode(text))
    }

    @Test fun comments_anywhere_and_indented_are_skipped_and_a_file_of_only_comments_is_blank() {
        val hand = "  // mine\n{\n  // also mine\n  \"filet\": \"link\", \"kind\": \"file\", \"to\": \"a.pdf\"\n}\n"
        val read = LinkFormat.decode(hand) as LinkText.Read
        assertEquals("a.pdf", read.link.to)
        assertEquals(LinkText.Blank, LinkFormat.decode("// nothing yet\n   // still nothing\n"))
    }

    @Test fun a_link_from_before_shown_shows_its_file_name() {
        val old = LinkFormat.decode("{\"filet\":\"link\",\"kind\":\"folder\",\"to\":\"x\"}") as LinkText.Read
        assertNull(old.link.shown)
        val blank = LinkFormat.decode("{\"filet\":\"link\",\"kind\":\"folder\",\"to\":\"x\",\"shown\":\"  \"}") as LinkText.Read
        assertNull(blank.link.shown)
    }

    // ── the three doors ──

    @Test fun make_a_link_starts_from_the_target_a_file_shown_without_its_extension() {
        val f = LinkForm.make(file("/storage/emulated/0/Documents/tax 2026.pdf"))
        assertEquals(LinkSheetMode.MAKE, f.mode)
        assertFalse(f.folder)
        assertEquals("tax 2026", f.shown)
        assertEquals("tax 2026.ft_lnk", f.fileName)
        assertEquals(top, f.home(top))
        val d = LinkForm.make(dir("/storage/emulated/0/Filet/Received"))
        assertTrue(d.folder)
        assertEquals("Received.ft_lnk", d.fileName)
        assertEquals("a folder named like a file keeps its dot", "v1.2", LinkForm.defaultShown("v1.2", isDir = true))
        assertEquals(".bashrc", LinkForm.defaultShown(".bashrc", isDir = false))
    }

    @Test fun a_new_link_sits_where_it_was_made_and_waits_for_a_target() {
        val f = LinkForm.new(file("/storage/emulated/0/Bills 2026.ft_lnk"))
        assertEquals("Bills 2026", f.shown)
        assertEquals(top, f.home(null))
        assertEquals("Choose a folder", f.missing())
    }

    @Test fun edit_reads_what_the_link_says() {
        val link = FiletLink(LinkKind.SEARCH, LinkReach.ANYWHERE, "Documents/Bills", query = "invoice", made = 9)
        val f = LinkForm.edit(file("/storage/emulated/0/b.ft_lnk"), link, local("/storage/emulated/0/Documents/Bills"), true)
        assertTrue(f.folder && f.search)
        assertEquals("invoice", f.query)
        assertEquals("b", f.shown)
        assertEquals(LinkReach.ANYWHERE, f.reach)
        // A target that is gone still says what kind it was.
        val gone = LinkForm.edit(file("/storage/emulated/0/c.ft_lnk"), link.copy(kind = LinkKind.FILE), null, null)
        assertFalse(gone.folder)
    }

    // ── nested choices ──

    @Test fun switching_to_a_file_drops_the_search_and_a_folder_target() {
        val f = LinkForm.make(dir("/storage/emulated/0/Bills")).copy(search = true, query = "x")
        val asFile = f.withKind(false)
        assertFalse(asFile.search)
        assertNull("a folder is not what a file link opens", asFile.target)
        assertEquals("Choose a file", asFile.missing())
        assertEquals(f, f.withKind(true))
    }

    @Test fun a_picked_target_sets_opens_and_renames_while_the_names_were_its_own() {
        val f = LinkForm.new(file("/storage/emulated/0/New link.ft_lnk"))
        val picked = f.withTarget(local("/storage/emulated/0/Music"), isDir = true)
        assertTrue(picked.folder)
        assertEquals("New link", picked.shown)
        val fromMake = LinkForm.make(dir("/storage/emulated/0/Music")).withTarget(local("/storage/emulated/0/a.pdf"), isDir = false)
        assertFalse(fromMake.folder)
        assertEquals("a", fromMake.shown)
        assertEquals("a.ft_lnk", fromMake.fileName)
        val typed = LinkForm.make(dir("/storage/emulated/0/Music")).withShown("Songs").withTarget(local("/storage/emulated/0/Pop"), isDir = true)
        assertEquals("a typed Shown as stays", "Songs", typed.shown)
    }

    @Test fun shown_as_names_the_file_until_the_file_is_named_on_its_own() {
        val f = LinkForm.make(dir("/storage/emulated/0/Bills")).withShown("Bills 2026")
        assertEquals("Bills 2026.ft_lnk", f.fileName)
        val own = f.copy(fileName = "b.ft_lnk").withShown("Other")
        assertEquals("b.ft_lnk", own.fileName)
        val edit = LinkForm.edit(file("/storage/emulated/0/x.ft_lnk"), null, null, null).withShown("Y")
        assertEquals("an existing link is renamed only by Link file", "x.ft_lnk", edit.fileName)
    }

    // ── what is written ──

    @Test fun shown_as_is_written_only_when_it_differs_from_the_file_name() {
        val f = LinkForm.make(dir("/storage/emulated/0/Bills"))
        assertNull(f.shownToWrite())
        assertEquals("My bills", f.copy(shown = "My bills").shownToWrite())
        assertNull(f.copy(shown = "  ").shownToWrite())
    }

    @Test fun the_search_is_written_only_for_a_folder_switched_on() {
        val f = LinkForm.make(dir("/storage/emulated/0/Bills")).copy(query = " invoice ")
        assertNull(f.queryToWrite())
        assertEquals("invoice", f.copy(search = true).queryToWrite())
        assertEquals("Type what to search for", f.copy(search = true, query = " ").missing())
    }

    @Test fun inside_is_forced_to_anywhere_when_the_folder_does_not_hold_the_target() {
        val f = LinkForm.make(dir("/storage/emulated/0/Music")).copy(place = local("/storage/emulated/0/Links"))
        val home = f.home(top)!!
        assertFalse(f.insideAllowed(home))
        assertEquals(LinkReach.ANYWHERE, f.reachFrom(home))
        assertEquals("../Music", f.link(home, null, 1)!!.to)
        assertEquals(LinkReach.INSIDE, f.copy(place = null).reachFrom(top))
    }

    @Test fun a_saved_edit_keeps_when_the_link_was_first_made() {
        val link = FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "A", made = 42)
        val f = LinkForm.edit(file("/storage/emulated/0/a.ft_lnk"), link, local("/storage/emulated/0/A"), true)
        assertEquals(42L, f.link(top, null, 1000)!!.made)
        assertEquals(1000L, LinkForm.make(dir("/storage/emulated/0/A")).link(top, null, 1000)!!.made)
    }

    @Test fun a_name_with_a_slash_cannot_be_made() {
        val f = LinkForm.make(dir("/storage/emulated/0/A")).copy(fileName = "a/b.ft_lnk")
        assertEquals("A name cannot hold /", f.missing())
        assertEquals("Name the link file", f.copy(fileName = ".ft_lnk").missing())
    }
}
