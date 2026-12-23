package dev.niccc2007.filet.handlers

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.SelectionAction
import dev.niccc2007.filet.browser.SelectionCallbacks
import dev.niccc2007.filet.browser.SelectionIcons
import dev.niccc2007.filet.browser.SelectionShape
import dev.niccc2007.filet.browser.selectionActions
import dev.niccc2007.filet.media.GalleryRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What each viewer's three-dot menu holds: the approved survey in
 * `docs/design/mockups/filet-viewer-menu-mock.html`, as rules.
 *
 * Bug identified here: every viewer had the hold menu's whole list, so the video's ran off the
 * screen and an editor offered to delete the file being edited.
 */
class ViewerRowsTest {
    private val icon = ImageVector.Builder("x", 1.dp, 1.dp, 1f, 1f).build()
    private val icons = SelectionIcons(icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon)
    private val on = SelectionCallbacks(
        copy = {}, move = {}, send = {}, delete = {}, compress = {}, rename = {},
        openWith = {}, details = {}, bookmark = {}, nearby = {}, shortcut = {},
        fastShare = {}, portal = {}, copyPath = {}, reveal = {}, folderIcon = {}, toLocker = {},
        release = {}, pdfPassword = {}, linkFile = {}, hideFromGallery = {}, showInGallery = {},
    )

    /** The registry for one open file, as a viewer asks for it. */
    private fun one(
        readOnly: String? = null,
        shape: SelectionShape = SelectionShape.files(1),
        hasMetadata: Boolean = false,
        announceable: Boolean = false,
        locker: Boolean = false,
    ) = selectionActions(
        count = 1,
        readOnly = readOnly,
        icons = icons,
        on = on,
        hasMetadata = hasMetadata,
        announceable = announceable,
        shape = shape,
        elsewhere = true,
        locker = locker,
    )

    private fun rows(
        kind: ViewerKind,
        all: List<SelectionAction> = one(),
        unsaved: Boolean = false,
        editing: Boolean = kind.edits,
        skip: Set<String> = emptySet(),
        inRun: Boolean = false,
    ) = ViewerRows.of(kind, all, icon, editing = editing, unsaved = unsaved, skip = skip, inRun = inRun)

    private fun ViewerRows.fileIds() = thisFile?.children.orEmpty().map { it.id }

    @Test
    fun `the quick rows are Share, Open location, Details and Open with, in that order`() {
        assertEquals(listOf("share", "reveal", "details", "openwith"), rows(ViewerKind.PDF).quick.map { it.id })
        // Share is the one Share ›, the same submenu as the hold menu.
        val share = rows(ViewerKind.PDF).quick.first()
        assertTrue("send" in share.children.map { it.id } && "fastshare" in share.children.map { it.id })
    }

    @Test
    fun `media with tags lifts Metadata to the top level, nothing else lifts more than two`() {
        val photo = rows(ViewerKind.PICTURE, one(shape = SelectionShape(1, media = 1), hasMetadata = true))
        assertEquals("metadata", photo.quick.last().id)
        for (k in ViewerKind.entries) assertTrue(k.name, k.kindRows.size <= 2)
        // A document with tags it could have is not a kind that lifts them.
        assertFalse("metadata" in rows(ViewerKind.CODE, one(hasMetadata = true)).quick.map { it.id })
    }

    @Test
    fun `This file holds the rest, Rename first and Delete last`() {
        val ids = rows(ViewerKind.PDF).fileIds()
        assertEquals(listOf("rename", "move", "copy", "bookmark", "shortcut", "copypath", "tolocker", "delete"), ids)
        assertEquals(ViewerRows.THIS_FILE_LABEL, rows(ViewerKind.PDF).thisFile?.label)
    }

    @Test
    fun `Copy and Move become Copy to and Move to, and Move says it closes the viewer`() {
        val file = rows(ViewerKind.PDF).thisFile!!.children.associateBy { it.id }
        assertEquals("Copy to…", file.getValue("copy").label)
        assertEquals("Move to…", file.getValue("move").label)
        assertEquals(ViewerRows.CLOSES, file.getValue("move").detail)
    }

    @Test
    fun `in a run of pictures, Move and Delete go on to the next one`() {
        val file = rows(ViewerKind.PICTURE, inRun = true).thisFile!!.children.associateBy { it.id }
        assertEquals(ViewerRows.THEN_NEXT, file.getValue("move").detail)
        assertEquals(ViewerRows.THEN_NEXT, file.getValue("delete").detail)
    }

    @Test
    fun `an editor never offers Delete, at any level`() {
        for (k in ViewerKind.entries.filter { it.edits }) {
            val r = rows(k)
            assertFalse(k.name, "delete" in r.fileIds() || "delete" in r.quick.map { it.id })
        }
        // A document is a viewer until Edit text is on.
        assertTrue("delete" in rows(ViewerKind.DOCUMENT).fileIds())
        assertFalse("delete" in rows(ViewerKind.DOCUMENT, editing = true).fileIds())
    }

    @Test
    fun `pure viewers keep Delete, last, inside This file and never at the top level`() {
        for (k in ViewerKind.entries.filter { !it.edits }) {
            val r = rows(k)
            assertEquals(k.name, "delete", r.fileIds().last())
            assertFalse(k.name, "delete" in r.quick.map { it.id })
        }
    }

    @Test
    fun `what the screen's own bar carries is not offered twice`() {
        val photo = rows(ViewerKind.PICTURE, skip = setOf("share", "delete"))
        assertFalse("share" in photo.quick.map { it.id })
        assertFalse("delete" in photo.fileIds())
    }

    @Test
    fun `an unsaved edit blocks only the rows that would lose it`() {
        val r = rows(ViewerKind.CODE, unsaved = true)
        for (a in r.quick + r.thisFile!!.children) {
            // unsaved edits block the dangerous buttons. or else
            if (a.id in ViewerRows.LOSES_EDITS) assertEquals(a.id, SAVE_FIRST, a.blocked) else assertNull(a.id, a.blocked)
        }
        assertEquals(SAVE_FIRST, r.thisFile!!.children.first { it.id == "move" }.blocked)
        assertNull(r.thisFile!!.children.first { it.id == "copy" }.blocked)
    }

    @Test
    fun `a read-only folder's own reason is kept`() {
        val r = rows(ViewerKind.PDF, one(readOnly = "This location is read-only"))
        assertEquals("This location is read-only", r.thisFile!!.children.first { it.id == "rename" }.blocked)
    }

    @Test
    fun `in the Locker the menu keeps only what the Locker allows`() {
        val r = rows(ViewerKind.PICTURE, one(locker = true))
        // Share and Open with stay: each asks before the file leaves the Locker.
        assertEquals(listOf("share", "reveal", "details", "openwith"), r.quick.map { it.id })
        assertEquals(listOf("rename", "move", "copy", "copypath", "release", "delete"), r.fileIds())
    }

    @Test
    fun `every row of the hold menu is placed or left out on purpose`() {
        // A row added to the registry later must be decided for viewers too, not silently lost.
        val placed = ViewerRows.QUICK + ViewerRows.THIS_FILE + ViewerKind.entries.flatMap { it.kindRows } + ViewerRows.LEFT_OUT
        val registries = listOf(
            // With a gallery gate that has every row in it, so the rows only a gate draws are seen too.
            selectionActions(1, null, icons, on, archive = true, otherPane = true, installable = true, hasMetadata = true,
                announceable = true, shape = SelectionShape(1, media = 1, audio = 1, playable = 1), elsewhere = true,
                gallery = GalleryRule.Rows("Send to native index", null, false, "/storage/emulated/0/Download/Private")),
            selectionActions(1, null, icons, on, shape = SelectionShape(1, pdf = 1), elsewhere = true),
            selectionActions(2, null, icons, on, shape = SelectionShape(2, folders = 2), announceable = true,
                gallery = GalleryRule.Rows(null, "Hide from gallery apps", false, null)),
            selectionActions(1, null, icons, on, shape = SelectionShape.files(1), locker = true),
        )
        for (id in registries.flatten().map { it.id }.toSet()) assertTrue("$id is in no list", id in placed)
    }

    @Test
    fun `no list names a row twice`() {
        val all = ViewerRows.QUICK + ViewerRows.THIS_FILE + ViewerRows.LEFT_OUT
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun `every row the player's This file page leaves out is on its panel whatever else is`() {
        val panel = java.io.File("src/main/java/dev/niccc2007/filet/handlers/PlayerParts.kt").readText().replace("\r\n", "\n")
        val main = panel.substringAfter("PanelPage.MAIN -> {").substringBefore("PanelPage.FILE -> {")
        val always = main.substringBefore("if (file != null) {")
        val label = mapOf("share" to "Share", "details" to "Details", "openwith" to "Open with", "reveal" to "Open location")
        for (id in PLAYER_PANEL_HAS) assertTrue(id, "PanelRow(\"${label.getValue(id)}\"" in always)
    }
}
