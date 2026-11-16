package dev.niccc2007.filet.links

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The link file's format and how its target is written and read back. See [LinkFormat], [LinkPaths]. */
class FiletLinkTest {

    private fun local(p: String) = VPath.of("local", p)
    private val top = local("/storage/emulated/0")

    // ── names ──

    @Test fun a_link_is_a_file_ending_in_ft_lnk_whatever_its_case() {
        assertTrue(LinkFormat.isLink("Received.ft_lnk"))
        assertTrue(LinkFormat.isLink("x.FT_LNK"))
        assertFalse(LinkFormat.isLink(".ft_lnk"))
        assertFalse(LinkFormat.isLink("Received.lnk"))
        assertFalse(LinkFormat.isLink(VNode(local("/a/b.ft_lnk"), isDir = true, size = -1, mtime = 0)))
    }

    @Test fun a_link_shows_its_name_without_the_extension() {
        assertEquals("tax 2026.pdf", LinkFormat.shownName("tax 2026.pdf.ft_lnk"))
        assertEquals("notes.txt", LinkFormat.shownName("notes.txt"))
        assertEquals("Received.ft_lnk", LinkFormat.fileName("Received"))
        assertEquals("Received.ft_lnk", LinkFormat.fileName("Received.ft_lnk"))
        assertEquals("Link.ft_lnk", LinkFormat.fileName("  "))
    }

    @Test fun a_taken_name_gets_a_number() {
        assertEquals("Received.ft_lnk", LinkFormat.unique("Received", listOf("DCIM")))
        assertEquals("Received 2.ft_lnk", LinkFormat.unique("Received", listOf("received.FT_LNK")))
        assertEquals("New link 3.ft_lnk", LinkFormat.unique("New link", listOf("New link.ft_lnk", "New link 2.ft_lnk")))
    }

    // ── the file ──

    @Test fun a_link_survives_a_round_trip() {
        val link = FiletLink(LinkKind.SEARCH, LinkReach.ANYWHERE, "../Music", id = 42, was = "local:///storage/emulated/0/Music", query = "live", made = 7)
        assertEquals(LinkText.Read(link), LinkFormat.decode(LinkFormat.encode(link)))
        val plain = FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "Filet/Received")
        assertEquals(LinkText.Read(plain), LinkFormat.decode(LinkFormat.encode(plain)))
    }

    @Test fun an_empty_file_is_a_new_link_and_other_text_is_not_a_link() {
        assertEquals(LinkText.Blank, LinkFormat.decode(""))
        assertEquals(LinkText.Blank, LinkFormat.decode("  \n"))
        assertEquals(LinkText.Blank, LinkFormat.decode("""{"filet":"link","to":""}"""))
        assertEquals(LinkText.Unreadable, LinkFormat.decode("hello"))
        assertEquals(LinkText.Unreadable, LinkFormat.decode("""{"to":"a"}"""))
        assertEquals(LinkText.Unreadable, LinkFormat.decode("""{"filet":"link","to":"a","kind":"rocket"}"""))
    }

    @Test fun a_link_written_by_hand_without_a_reach_reaches_only_inside() {
        val read = LinkFormat.decode("""{"filet":"link","kind":"folder","to":"a"}""") as LinkText.Read
        assertEquals(LinkReach.INSIDE, read.link.reach)
    }

    // ── drives ──

    @Test fun the_drive_a_path_is_on() {
        assertEquals(top, LinkPaths.driveOf(local("/storage/emulated/0/DCIM/Camera")))
        assertEquals(local("/storage/1A2B-3C4D"), LinkPaths.driveOf(local("/storage/1A2B-3C4D/Music")))
        assertEquals(VPath.of("smb", "/nas1"), LinkPaths.driveOf(VPath.of("smb", "/nas1/share/x")))
        assertFalse(LinkPaths.sameDrive(local("/storage/emulated/0/a"), local("/storage/1A2B-3C4D/a")))
    }

    // ── writing the target ──

    @Test fun inside_its_folder_a_link_writes_the_path_down() {
        assertEquals("Filet/Received", LinkPaths.toOf(top, local("/storage/emulated/0/Filet/Received"), LinkReach.INSIDE))
        assertEquals(".", LinkPaths.toOf(top, top, LinkReach.INSIDE))
    }

    @Test fun reaching_only_inside_cannot_point_outside() {
        assertNull(LinkPaths.toOf(local("/storage/emulated/0/Filet"), local("/storage/emulated/0/Music"), LinkReach.INSIDE))
        assertNull(
            LinkFormat.make(local("/storage/emulated/0/Filet"), local("/storage/emulated/0/Music"), true, LinkReach.INSIDE, null, null, 0),
        )
    }

    @Test fun anywhere_on_the_same_drive_is_relative_and_on_another_is_the_address() {
        val folder = local("/storage/emulated/0/Filet/Links")
        assertEquals("../../Music/Live", LinkPaths.toOf(folder, local("/storage/emulated/0/Music/Live"), LinkReach.ANYWHERE))
        val sd = local("/storage/1A2B-3C4D/Music")
        assertEquals(sd.toString(), LinkPaths.toOf(folder, sd, LinkReach.ANYWHERE))
        val share = VPath.of("smb", "/nas1/share/x")
        assertEquals(share.toString(), LinkPaths.toOf(folder, share, LinkReach.ANYWHERE))
    }

    // ── reading it back ──

    @Test fun every_kind_of_target_reads_back_to_where_it_was_written() {
        val folder = local("/storage/emulated/0/Filet/Links")
        for (target in listOf(
            local("/storage/emulated/0/Filet/Links/a/b"),
            folder,
            local("/storage/emulated/0/Music/Live"),
            local("/storage/1A2B-3C4D/Music"),
            VPath.of("smb", "/nas1/share/x"),
        )) {
            val link = LinkFormat.make(folder, target, true, LinkReach.ANYWHERE, null, null, 0)!!
            assertEquals(target.toString(), target, LinkPaths.resolve(folder, link))
        }
    }

    @Test fun a_folder_of_links_moved_whole_still_opens_what_is_inside_it() {
        val link = LinkFormat.make(local("/storage/emulated/0/Old"), local("/storage/emulated/0/Old/Received"), true, LinkReach.INSIDE, null, null, 0)!!
        // The same file, now on a share.
        val moved = VPath.of("smb", "/nas1/share/Old")
        assertEquals(VPath.of("smb", "/nas1/share/Old/Received"), LinkPaths.resolve(moved, link))
    }

    @Test fun a_link_cannot_climb_out_of_where_it_may_reach() {
        val folder = local("/storage/emulated/0/Filet")
        assertNull("inside, but climbing", LinkPaths.resolve(folder, FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "../Music")))
        assertNull("inside, but an address", LinkPaths.resolve(folder, FiletLink(LinkKind.FOLDER, LinkReach.INSIDE, "local:///etc")))
        assertNull("off its drive", LinkPaths.resolve(folder, FiletLink(LinkKind.FOLDER, LinkReach.ANYWHERE, "../../../../x")))
        assertNull("a bare root path", LinkPaths.resolve(folder, FiletLink(LinkKind.FOLDER, LinkReach.ANYWHERE, "/etc")))
        assertEquals(local("/storage/emulated/0/Music"), LinkPaths.resolve(folder, FiletLink(LinkKind.FOLDER, LinkReach.ANYWHERE, "../Music")))
    }

    @Test fun a_search_link_is_a_folder_and_its_words() {
        val link = LinkFormat.make(top, local("/storage/emulated/0/DCIM"), true, LinkReach.INSIDE, 9, "  holiday ", 5)!!
        assertEquals(LinkKind.SEARCH, link.kind)
        assertEquals("holiday", link.query)
        assertEquals(9L, link.id)
        val file = LinkFormat.make(top, local("/storage/emulated/0/a.pdf"), false, LinkReach.INSIDE, null, "holiday", 5)!!
        assertEquals("a file cannot be searched in", LinkKind.FILE, file.kind)
        assertNull(file.query)
    }

    @Test fun places_are_named_from_the_top_of_storage() {
        assertEquals("Filet/Received", LinkPaths.where(local("/storage/emulated/0/Filet/Received")))
        assertEquals("Internal storage", LinkPaths.where(top))
        assertEquals("storage/1A2B-3C4D/Music", LinkPaths.where(local("/storage/1A2B-3C4D/Music")))
    }
}
