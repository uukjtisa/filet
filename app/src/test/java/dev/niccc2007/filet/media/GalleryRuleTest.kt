package dev.niccc2007.filet.media

import dev.niccc2007.filet.media.GalleryRule.FileFact
import dev.niccc2007.filet.media.GalleryRule.FolderFact
import dev.niccc2007.filet.media.GalleryRule.Row
import dev.niccc2007.filet.media.NoMedia.Seen
import dev.niccc2007.filet.media.NoMedia.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When Send to native index, Hide and Show are offered, and what each press says. */
class GalleryRuleTest {

    private val root = "/storage/emulated/0"
    private val image = 1

    @Test fun missing_means_no_row_or_a_stale_one() {
        assertTrue(GalleryRule.missing(null, 2048, hiddenByFolder = false))
        assertFalse(GalleryRule.missing(Row(2048, image), 2048, false))
        // Stale: the row was made when the file was opened, at 0 bytes, and never read again.
        assertTrue(GalleryRule.missing(Row(0, image), 2048, false))
        assertTrue(GalleryRule.missing(Row(2048, GalleryRule.MEDIA_TYPE_NONE), 2048, false))
        // A size nobody read yet counts as bytes; an empty file's empty row is right.
        assertTrue(GalleryRule.missing(Row(0, image), -1, false))
        assertFalse(GalleryRule.missing(Row(0, image), 0, false))
        // A folder hides it: scanning would change nothing.
        assertFalse(GalleryRule.missing(null, 2048, hiddenByFolder = true))
    }

    @Test fun a_document_row_without_a_media_type_is_whole() {
        // A PDF's row has no media type by nature: not stale, so not sent again and again.
        assertFalse(GalleryRule.missing(Row(2048, GalleryRule.MEDIA_TYPE_NONE), 2048, false, expectsMedia = false))
        // Still missing with no row, or a 0-byte one.
        assertTrue(GalleryRule.missing(null, 2048, false, expectsMedia = false))
        assertTrue(GalleryRule.missing(Row(0, GalleryRule.MEDIA_TYPE_NONE), 2048, false, expectsMedia = false))
    }

    @Test fun add_counts_the_missing_ones() {
        val rows = GalleryRule.Rows.of(3, listOf(FileFact.Missing, FileFact.Seen, FileFact.Missing), emptyList())
        assertEquals("Send to native index · 2 of 3", rows.add)
        assertNull(GalleryRule.Rows.of(2, listOf(FileFact.Seen, FileFact.Refused(untyped = true)), emptyList()).add)
        assertEquals("Send to native index", GalleryRule.Rows.of(1, listOf(FileFact.Missing), emptyList()).add)
    }

    private val shown = FolderFact("$root/A", Seen.Shown(canHide = true))
    private val standard = FolderFact("$root/DCIM", Seen.Shown(canHide = false))
    private val own = FolderFact("$root/B", Seen.Hidden("$root/B", Why.MARKER))
    private val own2 = FolderFact("$root/E", Seen.Hidden("$root/E", Why.MARKER))
    private val above = FolderFact("$root/C/D", Seen.Hidden("$root/C", Why.MARKER))

    @Test fun one_folder_row_show_only_when_every_folder_has_its_own_nomedia() {
        val both = GalleryRule.Rows.of(2, emptyList(), listOf(own, own2))
        assertEquals("Show in gallery apps", both.nomedia)
        assertTrue(both.showing)
        // One without: Hide, counting the ones it would hide.
        val mixed = GalleryRule.Rows.of(3, emptyList(), listOf(own, shown, standard))
        assertEquals("Hide from gallery apps · 1 of 3", mixed.nomedia)
        assertFalse(mixed.showing)
        assertEquals("Hide from gallery apps", GalleryRule.Rows.of(1, emptyList(), listOf(shown)).nomedia)
    }

    @Test fun no_folder_row_where_it_would_not_hold_or_files_are_selected_too() {
        // DCIM: Android deletes a .nomedia there.
        assertNull(GalleryRule.Rows.of(1, emptyList(), listOf(standard)).nomedia)
        // Folders only.
        assertNull(GalleryRule.Rows.of(2, listOf(FileFact.Seen), listOf(shown)).nomedia)
        // Hidden from above: the dim row names that folder instead.
        val under = GalleryRule.Rows.of(1, emptyList(), listOf(above))
        assertNull(under.nomedia)
        assertEquals("$root/C", under.hider)
    }

    @Test fun the_hider_is_named_only_when_there_is_one() {
        val one = GalleryRule.Rows.of(2, listOf(FileFact.Hidden("$root/X", Why.MARKER), FileFact.Hidden("$root/X", Why.MARKER)), emptyList())
        assertEquals("$root/X", one.hider)
        val two = GalleryRule.Rows.of(2, listOf(FileFact.Hidden("$root/X", Why.MARKER), FileFact.Hidden("$root/Y", Why.MARKER)), emptyList())
        assertNull(two.hider)
        // A dot is not undone by Show, so it leads nowhere.
        assertNull(GalleryRule.Rows.of(1, listOf(FileFact.Hidden("$root/.x", Why.DOT)), emptyList()).hider)
    }

    @Test fun send_says_what_happened() {
        assertEquals("Sent to the native index. Your apps can see it in a few seconds.", GalleryRule.addReport(1, 0, 0, emptyList()))
        assertEquals("Sent 3 to the native index. Your apps can see them in a few seconds.", GalleryRule.addReport(3, 0, 0, emptyList()))
        assertEquals("It's already in the native index.", GalleryRule.addReport(0, 1, 0, emptyList()))
        assertEquals("They're all already in the native index.", GalleryRule.addReport(0, 4, 0, emptyList()))
        assertEquals(
            "Sent 2 to the native index. Your apps can see them in a few seconds. 1 was already there.",
            GalleryRule.addReport(2, 1, 0, emptyList()),
        )
        assertEquals("Android's index wouldn't take it.", GalleryRule.addReport(0, 0, 1, emptyList()))
        assertEquals(
            "Android took it in, but not as a picture, video or sound, so galleries won't show it.",
            GalleryRule.addReport(0, 0, 0, emptyList(), untyped = 1),
        )
        assertEquals(
            "Not sent: Pictures/Old is hidden from gallery apps. Show that folder in gallery apps first.",
            GalleryRule.addReport(0, 0, 0, listOf("$root/Pictures/Old")),
        )
        assertEquals(
            "Sent to the native index. Your apps can see it in a few seconds. 1 not sent: Old is hidden from gallery apps.",
            GalleryRule.addReport(1, 0, 0, listOf("$root/Old")),
        )
        assertTrue(GalleryRule.addReport(0, 0, 0, emptyList(), dotted = 1).startsWith("Not sent: Android keeps a file out"))
    }

    @Test fun hide_and_show_say_what_happened() {
        assertEquals(
            "Old is hidden from gallery apps. The files stay where they are.",
            GalleryRule.folderReport(hide = true, done = listOf("Old"), failed = emptyList()),
        )
        assertEquals("3 folders show in gallery apps again.", GalleryRule.folderReport(false, listOf("a", "b", "c"), emptyList()))
        assertEquals(
            "Couldn't hide Old (and 1 more): read-only",
            GalleryRule.folderReport(true, emptyList(), listOf("Old" to "read-only", "New" to "read-only")),
        )
        assertTrue(GalleryRule.folderReport(true, emptyList(), emptyList()).startsWith("Nothing to hide"))
    }

    @Test fun details_say_whether_gallery_apps_see_it_and_why_not() {
        assertEquals("Shown in gallery apps", GalleryRule.folderLine(FolderFact("$root/A", Seen.Shown(true))))
        assertEquals(
            "Always shown: Android keeps this folder in gallery apps",
            GalleryRule.folderLine(FolderFact("$root/DCIM", Seen.Shown(false))),
        )
        assertEquals(
            "Hidden from gallery apps by a .nomedia file in this folder",
            GalleryRule.folderLine(FolderFact("$root/A", Seen.Hidden("$root/A", Why.MARKER))),
        )
        assertEquals(
            "Hidden from gallery apps by Work",
            GalleryRule.folderLine(FolderFact("$root/Work/A", Seen.Hidden("$root/Work", Why.MARKER))),
        )
        assertEquals(
            "Hidden from gallery apps: its name starts with a dot",
            GalleryRule.folderLine(FolderFact("$root/.x", Seen.Hidden("$root/.x", Why.DOT))),
        )
        assertEquals("Not in the native index yet", GalleryRule.fileLine(FileFact.Missing))
        assertEquals("In the native index", GalleryRule.fileLine(FileFact.Seen))
        assertEquals("In the native index, not as media: galleries won't show it", GalleryRule.fileLine(FileFact.Refused(untyped = true)))
        assertEquals("Hidden from gallery apps by Work", GalleryRule.fileLine(FileFact.Hidden("$root/Work", Why.MARKER)))
    }
}
