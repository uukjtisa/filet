package dev.niccc2007.filet.browser

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.handlers.SHARE_INTERNET
import dev.niccc2007.filet.handlers.SHARE_NEARBY
import dev.niccc2007.filet.handlers.SHARE_OTHER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one list both renderings draw.
 *
 * The reason this is a list rather than two composables: the bar and the menu show the same
 * actions, and two hand-written copies drift. The drift is always the same shape - an action
 * added to one, or blocked in one and live in the other - and the second one is a real bug,
 * because the live copy then lets somebody rename four files at once.
 *
 * So the assertions here are about the *rules*, not about any one button.
 */
class SelectionActionsTest {

    private val icon = ImageVector.Builder("x", 1.dp, 1.dp, 1f, 1f).build()
    private val icons = SelectionIcons(
        icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon,
    )

    private var ran = ""
    private val callbacks = SelectionCallbacks(
        copy = { ran = "copy" },
        move = { ran = "move" },
        send = { ran = "send" },
        delete = { ran = "delete" },
        compress = { ran = "compress" },
        rename = { ran = "rename" },
        openWith = { ran = "openWith" },
        details = { ran = "details" },
        bookmark = { ran = "bookmark" },
        nearby = { ran = "nearby" },
        shortcut = { ran = "shortcut" },
        extractHere = { ran = "extractHere" },
        extractToOtherPane = { ran = "extractToOtherPane" },
        addToPlaylist = { ran = "addToPlaylist" },
        enqueue = { ran = "enqueue" },
    )

    private fun actions(
        count: Int,
        readOnly: String? = null,
        archive: Boolean = false,
        otherPane: Boolean = false,
        picking: Boolean = false,
        shape: SelectionShape = SelectionShape.files(count),
        announceable: Boolean = false,
        beatMapped: Int? = null,
        gallery: dev.niccc2007.filet.media.GalleryRule.Rows? = null,
        locker: Boolean = false,
        on: SelectionCallbacks = callbacks,
    ) = selectionActions(
        count, readOnly, icons, on, archive, otherPane, picking,
        announceable = announceable,
        shape = shape,
        beatMapped = beatMapped,
        gallery = gallery,
        locker = locker,
    )

    /** Music ›'s rows, by id. */
    private fun music(list: List<SelectionAction>) = list.single { it.id == "music" }.children.associateBy { it.id }

    private val extractIds = listOf("extract", "extractother")

    @Test fun single_item_actions_are_absent_for_a_multi_selection_not_blocked() {
        // The rule since the menu review: a row that cannot act on this selection is not shown.
        // Rename on four files is not unavailable, it is meaningless.
        val many = actions(4).map { it.id }
        for (id in listOf("rename", "openwith", "shortcut")) {
            assertTrue("$id should be absent for a multi-selection", id !in many)
        }
        val one = actions(1).map { it.id }
        for (id in listOf("rename", "openwith", "details", "shortcut")) {
            assertTrue("$id should be offered for one file", id in one)
        }
    }

    @Test fun details_sums_up_a_multi_selection() {
        // Several items get one summary card: their size together and what they share.
        assertTrue("details" in actions(4).map { it.id })
    }

    @Test fun every_action_has_a_unique_id_and_a_label() {
        val all = actions(1)
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertTrue(all.none { it.label.isBlank() })
    }

    @Test fun nothing_offered_is_blocked_for_a_reason_the_selection_could_not_fix() {
        // Only the volume being read-only may leave a row present and blocked. Every other
        // obstacle removes the row instead.
        for (shape in listOf(
            SelectionShape(1), SelectionShape(4, folders = 2), SelectionShape(3, playable = 3, media = 3),
        )) {
            assertTrue(actions(shape.count, shape = shape, announceable = true).all { it.blocked == null })
        }
    }

    // -- the gates, per type --

    @Test fun music_exists_only_when_audio_is_selected() {
        for (shape in listOf(SelectionShape(1), SelectionShape(1, folders = 1), SelectionShape(1, playable = 1, media = 1))) {
            // A PDF, a folder, and - since Music › - a video on its own.
            assertTrue(shape.toString(), "music" !in actions(1, shape = shape).map { it.id })
        }
        val song = music(actions(1, shape = SelectionShape(1, playable = 1, media = 1, audio = 1)))
        assertEquals("Add to playlist", song.getValue("playlist").label)
        assertEquals("Add to queue", song.getValue("queue").label)
        assertEquals("Make beat maps", song.getValue("beatmap").label)
    }

    @Test fun the_music_rows_are_never_at_the_top_level() {
        val ids = actions(3, shape = SelectionShape(3, playable = 3, media = 3, audio = 3)).map { it.id }
        for (id in listOf("playlist", "queue", "beatmap")) assertTrue("$id is under Music", id !in ids)
    }

    @Test fun a_mixed_selection_keeps_the_row_and_says_how_many_it_takes() {
        // Eleven songs and a screenshot: the music actions stay, and do not claim the screenshot.
        val all = actions(12, shape = SelectionShape(12, playable = 11, media = 12, audio = 11), announceable = true)
        val mixed = music(all)
        assertEquals("Add to playlist · 11 of 12", mixed.getValue("playlist").label)
        assertEquals("Add to queue · 11 of 12", mixed.getValue("queue").label)
        // All twelve are files, so the native index row is unqualified.
        assertEquals("Send to native index", all.associateBy { it.id }.getValue("gallery").label)
    }

    @Test fun make_beat_maps_goes_once_every_track_has_one() {
        val three = SelectionShape(3, playable = 3, media = 3, audio = 3)
        assertTrue("beatmap" !in music(actions(3, shape = three, beatMapped = 3)))
        assertEquals("Make beat maps · 2 of 3", music(actions(3, shape = three, beatMapped = 1)).getValue("beatmap").label)
        // Not known yet: offered for every track, as before; the press checks again.
        assertEquals("Make beat maps", music(actions(3, shape = three, beatMapped = null)).getValue("beatmap").label)
    }

    @Test fun send_to_native_index_needs_a_file_on_this_device() {
        val photo = SelectionShape(1, media = 1)
        assertTrue("gallery" in actions(1, shape = photo, announceable = true).map { it.id })
        // On a share: the phone's index cannot hold it.
        assertTrue("gallery" !in actions(1, shape = photo, announceable = false).map { it.id })
        // A document on the phone: missing from Android's index, the apps that list files
        // through it cannot see it, so it is offered as a photo is.
        assertTrue("gallery" in actions(1, shape = SelectionShape(1), announceable = true).map { it.id })
        // Folders are not sent; files are counted among them.
        val some = actions(3, shape = SelectionShape(3, folders = 2), announceable = true).associateBy { it.id }
        assertEquals("Send to native index · 1 of 3", some.getValue("gallery").label)
        assertTrue("gallery" !in actions(1, shape = SelectionShape(1, folders = 1), announceable = true).map { it.id })
    }

    @Test fun send_to_native_index_carries_its_info_circle() {
        val row = actions(1, shape = SelectionShape(1), announceable = true).single { it.id == "gallery" }
        assertEquals(dev.niccc2007.filet.media.GalleryRule.SEND_INFO, row.info)
        // One circle per row where it is needed, not on every row.
        assertTrue(actions(1, shape = SelectionShape(1), announceable = true).filter { it.info != null }.map { it.id } == listOf("gallery"))
    }

    private val galleryOn = callbacks.copy(
        hideFromGallery = { ran = "hide" },
        showInGallery = { ran = "show" },
    )

    private fun rows(add: String? = null, nomedia: String? = null, showing: Boolean = false, hider: String? = null) =
        dev.niccc2007.filet.media.GalleryRule.Rows(add, nomedia, showing, hider)

    @Test fun gallery_row_only_where_the_gallery_is_missing_something() {
        val photos = SelectionShape(2, media = 2)
        // Both already in the gallery: no row. It was on every photo on the phone.
        assertTrue("gallery" !in actions(2, shape = photos, announceable = true, gallery = rows()).map { it.id })
        // One missing: the row counts it.
        val one = actions(2, shape = photos, announceable = true, gallery = rows(add = "Send to native index · 1 of 2"))
        assertEquals("Send to native index · 1 of 2", one.single { it.id == "gallery" }.label)
        // Not known yet: offered as before, and the press checks again.
        assertEquals("Send to native index", actions(2, shape = photos, announceable = true, gallery = null).single { it.id == "gallery" }.label)
        // Never for a file on a share, whatever the rows say.
        assertTrue("gallery" !in actions(2, shape = photos, announceable = false, gallery = rows(add = "Send to native index")).map { it.id })
    }

    @Test fun one_folder_row_hides_or_shows_and_runs_the_matching_callback() {
        val folder = SelectionShape(1, folders = 1)
        val hide = actions(1, shape = folder, announceable = true, gallery = rows(nomedia = "Hide from gallery apps"), on = galleryOn)
        val row = hide.single { it.id == "nomedia" }
        assertEquals("Hide from gallery apps", row.label)
        assertNotNull("Hide says the files stay", row.detail)
        row.run()
        assertEquals("hide", ran)
        val show = actions(1, shape = folder, announceable = true, gallery = rows(nomedia = "Show in gallery apps", showing = true), on = galleryOn)
        show.single { it.id == "nomedia" }.run()
        assertEquals("show", ran)
        // Read-only: there, and dim with the reason, as Rename is.
        val ro = actions(1, readOnly = "This card is read-only", shape = folder, announceable = true, gallery = rows(nomedia = "Hide from gallery apps"), on = galleryOn)
        assertEquals("This card is read-only", ro.single { it.id == "nomedia" }.blocked)
        // A surface that does not offer it draws no row that does nothing.
        assertTrue(actions(1, shape = folder, announceable = true, gallery = rows(nomedia = "Hide from gallery apps")).none { it.id == "nomedia" })
        // Not known yet: no row, since which one depends on the folder.
        assertTrue(actions(1, shape = folder, announceable = true, gallery = null, on = galleryOn).none { it.id == "nomedia" })
    }

    @Test fun something_a_folder_hides_gets_a_dim_row_naming_that_folder() {
        val photo = SelectionShape(1, media = 1)
        val list = actions(1, shape = photo, announceable = true, gallery = rows(hider = "/storage/emulated/0/Download/Private"))
        assertTrue("gallery" !in list.map { it.id })
        val row = list.single { it.id == "hiddenby" }
        assertEquals("Hidden from gallery by this folder", row.label)
        assertEquals("Download/Private. Its menu has Show in gallery apps.", row.blocked)
    }

    @Test fun the_gallery_rows_stay_out_of_the_locker() {
        val all = rows(add = "Send to native index", nomedia = "Hide from gallery apps", hider = "/storage/emulated/0/x")
        val list = actions(1, shape = SelectionShape(1, media = 1), announceable = true, gallery = all, locker = true, on = galleryOn)
        assertTrue(list.none { it.id in setOf("gallery", "nomedia", "hiddenby") })
    }

    @Test fun send_to_and_open_with_are_for_files_not_folders() {
        val folder = actions(1, shape = SelectionShape(1, folders = 1))
        assertTrue("send" !in ways(folder).map { it.id })
        assertTrue("openwith" !in folder.map { it.id })
        // But a folder can still be renamed, described, shortcut, bookmarked and shared.
        for (id in listOf("rename", "details", "shortcut", "bookmark", "copy", "move", "compress", "share")) {
            assertTrue("$id applies to a folder", id in folder.map { it.id })
        }
        val mixed = ways(actions(3, shape = SelectionShape(3, folders = 1))).associateBy { it.id }
        assertEquals("Send to\u2026 · 2 of 3", mixed.getValue("send").label)
    }

    /** The rows under Share. */
    private fun ways(all: List<SelectionAction>) = all.single { it.id == "share" }.children

    @Test fun a_read_only_volume_blocks_everything_that_writes_and_nothing_that_does_not() {
        val ro = actions(1, readOnly = "This volume is read-only").associateBy { it.id }
        for (id in listOf("move", "delete", "compress", "rename")) {
            assertNotNull("$id writes and must be blocked", ro.getValue(id).blocked)
        }
        for (id in listOf("copy", "share", "details", "bookmark", "shortcut")) {
            assertNull("$id only reads and must stay available", ro.getValue(id).blocked)
        }
        for (way in ro.getValue("share").children) assertNull("${way.id} only reads", way.blocked)
    }

    @Test fun read_only_blocks_rename_for_one_file_and_the_multi_rule_still_removes_it() {
        val one = actions(1, readOnly = "This volume is read-only").associateBy { it.id }
        assertEquals("This volume is read-only", one.getValue("rename").blocked)
        assertTrue("rename" !in actions(5, readOnly = "This volume is read-only").map { it.id })
    }

    @Test fun delete_is_the_only_dangerous_one_and_it_is_last() {
        val all = actions(1)
        assertEquals(listOf("delete"), all.filter { it.danger }.map { it.id })
        assertEquals("delete", all.last().id)
    }

    @Test fun the_groups_run_in_order_and_never_interleave() {
        // The divider is drawn where the group changes, so a group appearing twice would draw
        // a divider in the middle of nothing.
        val seen = ArrayList<SelectionAction.Group>()
        for (a in actions(1)) if (seen.lastOrNull() != a.group) seen += a.group
        assertEquals(seen, seen.distinct())
    }

    @Test fun each_action_runs_its_own_callback() {
        // The failure this catches is a copy-paste in the list: two entries wired to the same
        // lambda, which in a menu of eleven is genuinely hard to see by reading.
        for (action in leaves(actions(1))) {
            ran = ""
            action.run()
            assertTrue("${action.id} ran nothing", ran.isNotEmpty())
        }
    }

    /** The rows that run: a row with a submenu runs nothing itself, its rows do. */
    private fun leaves(all: List<SelectionAction>) = all.flatMap { if (it.children.isEmpty()) listOf(it) else it.children }

    @Test fun share_holds_every_way_under_three_headings_with_send_to_last() {
        val wired = callbacks.copy(portal = { ran = "portal" }, fastShare = { ran = "fastShare" })
        val share = selectionActions(count = 1, readOnly = null, icons = icons, on = wired).single { it.id == "share" }
        assertEquals(listOf("portal", "fastshare", "nearby", "send"), share.children.map { it.id })
        assertEquals(listOf(SHARE_INTERNET, SHARE_NEARBY, SHARE_NEARBY, SHARE_OTHER), share.children.map { it.section })
        // One entry, not four scattered: none of its rows is also a row of the menu. Send was.
        val top = selectionActions(count = 1, readOnly = null, icons = icons, on = wired).map { it.id }
        for (child in share.children) assertTrue(child.id !in top)
    }

    @Test fun share_rows_are_the_dialogue_rows() {
        // The submenu and the share dialogue are both built from ShareTarget, so the same
        // selection gets the same ways under the same names in the same order in both.
        val wired = callbacks.copy(portal = {}, fastShare = {})
        for (shape in listOf(SelectionShape(1), SelectionShape(2, folders = 2), SelectionShape(3, folders = 1))) {
            for (local in listOf(true, false)) {
                val rows = selectionActions(shape.count, null, icons, wired, shape = shape, local = local)
                    .single { it.id == "share" }.children
                val dialogue = dev.niccc2007.filet.handlers.shareTargets(shape.files, shape.folders, local)
                assertEquals("$shape local=$local", dialogue.map { it.id }, rows.map { it.id })
                assertEquals(dialogue.map { it.section }, rows.map { it.section })
            }
        }
    }

    @Test fun away_from_this_phone_the_ways_that_serve_from_it_are_absent() {
        val wired = callbacks.copy(portal = {}, fastShare = {})
        val ids = selectionActions(1, null, icons, wired, local = false).single { it.id == "share" }.children.map { it.id }
        assertEquals(listOf("portal", "send"), ids)
    }

    @Test fun the_bar_opens_the_dialogue_where_one_is_wired() {
        var opened = false
        val share = selectionActions(1, null, icons, callbacks.copy(share = { opened = true }))
            .single { it.id == "share" }
        share.opens!!.invoke()
        assertTrue(opened)
        // The menus pass no dialogue, and open the submenu.
        assertNull(actions(1).single { it.id == "share" }.opens)
    }

    @Test fun no_two_actions_share_a_callback() {
        val fired = leaves(actions(1)).map { action ->
            ran = ""
            action.run()
            ran
        }
        assertEquals(fired.size, fired.toSet().size)
    }

    // -- extracting, which is the one family of rows that is absent rather than blocked --

    @Test fun a_selection_that_is_not_an_archive_has_no_extract_rows_at_all() {
        // Absent, not disabled, and this is the one exception to the rule above. "Extract" on a
        // photo is not a thing that is unavailable, it is a thing that means nothing - and a
        // blocked row would need a sentence explaining that a JPEG is not an archive.
        val ids = actions(1, archive = false).map { it.id }
        for (id in extractIds) assertTrue("$id should not be offered", id !in ids)
    }

    @Test fun an_archive_gets_one_extract_and_the_other_pane_only_when_there_is_one() {
        val single = actions(1, archive = true).map { it.id }
        assertTrue("extract" in single)
        // "Extract here" and "Extract to..." were two rows differing only in where they
        // aimed. The ghosts follow the folder now, so standing still is "here" and walking is
        // "to", and a second row would describe a difference that no longer exists.
        assertTrue("extracthere" !in single)
        assertTrue("extractto" !in single)
        // No second pane on screen, so no row pointing at one.
        assertTrue("extractother" !in single)

        val split = actions(1, archive = true, otherPane = true).map { it.id }
        assertTrue("extractother" in split)
    }

    @Test fun extract_is_offered_on_a_read_only_volume_because_the_destination_can_move() {
        val all = actions(1, readOnly = "This volume is read-only.", archive = true).associateBy { it.id }
        // The near-miss this pins. "Extract here" WAS blocked here and "Extract to..." was
        // not, because the second put the files elsewhere. Merging them naively would have
        // carried the block onto the only row left - so browsing an archive inside a
        // read-only volume, which is precisely when extracting elsewhere is wanted, would
        // have offered one greyed-out row and no way forward.
        //
        // The row always starts; the DESTINATION refuses. `ExtractCard` names the reason and
        // goes live the moment somebody walks somewhere writable.
        assertNull(all.getValue("extract").blocked)
    }

    @Test fun the_extract_rows_sit_with_compress_rather_than_among_the_places() {
        val all = actions(1, archive = true, otherPane = true).associateBy { it.id }
        for (id in extractIds) {
            assertEquals(id, SelectionAction.Group.EDIT, all.getValue(id).group)
        }
    }

    @Test fun adding_the_extract_rows_changes_nothing_else() {
        // The blast radius. A flag that quietly reordered or reworded the other rows would be a
        // much harder bug to see than one that fails here.
        val without = actions(1, archive = false).map { it.id }
        val with = actions(1, archive = true, otherPane = true).map { it.id }
        assertEquals(without, with.filter { it !in extractIds })
    }

    @Test fun each_extract_row_reaches_its_own_callback() {
        val all = actions(1, archive = true, otherPane = true).associateBy { it.id }
        for ((id, expected) in listOf(
            "extract" to "extractHere",
            "extractother" to "extractToOtherPane",
        )) {
            ran = ""
            all.getValue(id).run()
            assertEquals(id, expected, ran)
        }
    }

    // -- picking for another app --

    @Test fun delete_is_absent_while_picking_rather_than_merely_blocked() {
        // Somebody who reached this screen through another app's chooser came to CHOOSE a
        // file. A destructive action one tap away from the one they meant is the screen
        // failing them. Blocked would not be enough: a blocked row is still a row they can
        // press, and the answer would be a sentence about why they cannot delete during a
        // pick, which nobody asked.
        val ids = actions(1, picking = true).map { it.id }
        assertTrue("delete must not be offered while picking", "delete" !in ids)
    }

    @Test fun everything_that_is_not_destructive_survives_a_pick() {
        // The other half, and the reason this is a removal of one row rather than a stripped
        // screen: a picker you cannot search, copy a path from or look at properties in is a
        // worse file manager than the one it was called to replace.
        val ids = actions(1, picking = true).map { it.id }
        for (id in listOf("copy", "share", "openwith", "details", "bookmark", "shortcut")) {
            assertTrue("$id should survive a pick", id in ids)
        }
    }

    @Test fun picking_changes_nothing_else_about_the_list() {
        val normal = actions(1).map { it.id }
        val picker = actions(1, picking = true).map { it.id }
        assertEquals(normal.filter { it != "delete" }, picker)
    }
}
