package dev.niccc2007.filet.browser

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.ops.CheckReports
import dev.niccc2007.filet.ui.dialogs.StatusTone
import dev.niccc2007.filet.vfs.provider.CheckReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The split archive tools' decisions that can be wrong without a screen: which menu rows a
 * selection gets, what a report says, the part names shown, the size a Split sheet opens on, and
 * a report surviving the trip to disk.
 */
class ArchiveToolsTest {

    private val icon = ImageVector.Builder("x", 1.dp, 1.dp, 1f, 1f).build()
    private val icons = SelectionIcons(icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon)
    private var ran = ""
    private val on = SelectionCallbacks(
        copy = {}, move = {}, send = {}, delete = {}, compress = {}, rename = {}, openWith = {},
        details = {}, bookmark = {}, nearby = {}, shortcut = {},
        mergeParts = { ran = "merge" }, splitParts = { ran = "split" }, checkArchive = { ran = "check" },
    )

    private fun rows(tools: ArchiveTools?) =
        selectionActions(1, null, icons, on, archive = tools != null, archiveTools = tools).associateBy { it.id }

    @Test fun a_part_of_a_whole_set_offers_merge_split_and_check() {
        val r = rows(ArchiveTools(set = true))
        assertNull(r.getValue("mergeparts").blocked)
        assertNull(r.getValue("splitparts").blocked)
        r.getValue("checkarchive").run()
        assertEquals("check", ran)
    }

    @Test fun a_single_archive_offers_split_and_check_but_no_merge() {
        val r = rows(ArchiveTools(set = false))
        assertFalse("mergeparts" in r)
        assertTrue("splitparts" in r)
        assertTrue("checkarchive" in r)
    }

    @Test fun an_app_file_is_never_offered_split_and_keeps_check() {
        val r = rows(ArchiveTools(set = false, canSplit = false))
        assertFalse("splitparts" in r)
        assertTrue("checkarchive" in r)
    }

    @Test fun a_rar_set_keeps_check_and_says_why_it_cannot_merge() {
        val why = "RAR sets can't be merged: Filet doesn't write RAR."
        val r = rows(ArchiveTools(set = true, mergeBlocked = why, rar = true))
        assertEquals(why, r.getValue("mergeparts").blocked)
        assertFalse("splitparts" in r)
        assertNull(r.getValue("checkarchive").blocked)
    }

    @Test fun a_set_with_a_part_missing_says_which_on_merge_and_split() {
        val why = "backup.7z.003 is missing, so this set can't be merged."
        val r = rows(ArchiveTools(set = true, mergeBlocked = why, splitBlocked = why.replace("merged", "split")))
        assertEquals(why, r.getValue("mergeparts").blocked)
        assertTrue(r.getValue("splitparts").blocked!!.contains("backup.7z.003"))
        assertNull(r.getValue("checkarchive").blocked)
    }

    @Test fun not_an_archive_has_none_of_the_rows() {
        val r = rows(null)
        assertFalse(listOf("mergeparts", "splitparts", "checkarchive").any { it in r })
    }

    @Test fun a_report_says_each_kind_of_finding_once_in_its_colour() {
        val lines = SplitWords.reportLines(
            CheckReport("backup.7z", files = 214, damaged = listOf("clip.mp4", "scan-04.jpg"), missingParts = listOf("backup.7z.003")),
        )
        assertEquals(
            listOf(
                StatusTone.GOOD to "212 files read back whole",
                StatusTone.BAD to "2 damaged: clip.mp4, scan-04.jpg",
                StatusTone.WARN to "Missing part: backup.7z.003",
            ),
            lines,
        )
    }

    @Test fun an_unreadable_archive_says_only_that_and_what_is_missing() {
        val lines = SplitWords.reportLines(CheckReport("a.zip", files = 0, damaged = emptyList(), unreadable = "a.zip can't be read at all."))
        assertEquals(listOf(StatusTone.BAD to "a.zip can't be read at all."), lines)
    }

    @Test fun a_broken_stream_and_locked_files_are_named() {
        val lines = SplitWords.reportLines(
            CheckReport("a.tar.gz", files = 3, damaged = listOf("b.bin"), locked = 1, stoppedAt = "b.bin"),
        )
        assertTrue(lines.contains(StatusTone.WARN to "The archive breaks in b.bin, so nothing after it could be read"))
        assertTrue(lines.any { it.first == StatusTone.QUIET && it.second.startsWith("1 locked") })
    }

    @Test fun a_long_damaged_list_is_cut_after_five() {
        val bad = (1..8).map { "f$it" }
        val line = SplitWords.reportLines(CheckReport("a.zip", files = 8, damaged = bad)).single { it.first == StatusTone.BAD }.second
        assertEquals("8 damaged: f1, f2, f3, f4, f5 and 3 more", line)
    }

    @Test fun the_parts_line_names_a_short_set_whole_and_a_long_one_by_its_ends() {
        assertEquals("2 parts: b.7z.001, b.7z.002", SplitWords.partsLine(listOf("b.7z.001", "b.7z.002")))
        assertEquals("12 parts: b.7z.001 … b.7z.012", SplitWords.partsLine((1..12).map { "b.7z.%03d".format(it) }))
    }

    @Test fun a_merged_name_must_be_usable_and_free() {
        assertEquals("The archive needs a name.", SplitWords.nameProblem("  ", ".7z") { false })
        assertTrue(SplitWords.nameProblem("a/b", ".7z") { false }!!.contains("/"))
        assertEquals("backup.7z is already there.", SplitWords.nameProblem("backup", ".7z") { it == "backup.7z" })
        assertNull(SplitWords.nameProblem("backup", ".7z") { false })
    }

    @Test fun the_space_line_says_what_is_short() {
        assertTrue(SplitWords.spaceLine(10, 20).startsWith("Needs"))
        assertTrue(SplitWords.spaceLine(20, 10).endsWith("Make room first."))
    }

    @Test fun split_opens_on_the_largest_size_that_still_makes_two_parts() {
        val mb = 1024L * 1024
        val i = SplitPick.presetFor(1200 * mb, null)
        assertEquals("700 MB", PartSizes.PRESETS[i].first)
        assertEquals("5 MB", PartSizes.PRESETS[SplitPick.presetFor(3 * mb, null)].first)
        // A set already cut at a preset opens on that preset.
        assertEquals("100 MB", PartSizes.PRESETS[SplitPick.presetFor(1200 * mb, 100 * mb)].first)
    }

    @Test fun a_report_comes_back_from_disk_as_it_went() {
        val r = CheckReport("backup.7z", 214, listOf("clip.mp4"), locked = 2, missingParts = listOf("backup.7z.003"), stoppedAt = null)
        assertEquals(r, CheckReports.decode(CheckReports.encode(r)))
        val u = CheckReport("a.zip", 0, emptyList(), unreadable = "nope")
        assertEquals(u, CheckReports.decode(CheckReports.encode(u)))
    }

    @Test fun the_row_line_counts_the_findings() {
        assertEquals("212 whole · 2 damaged · 1 part missing", CheckReports.line(CheckReport("b.7z", 214, listOf("a", "b"), missingParts = listOf("b.7z.003"))))
    }

    @Test fun a_part_names_its_set_where_the_row_shows_a_kind() {
        val pieces = listOf(RowDetails.Piece(DetailPart.SIZE, "300 MB"), RowDetails.Piece(DetailPart.KIND, "002"))
        assertEquals(
            listOf(RowDetails.Piece(DetailPart.SIZE, "300 MB"), RowDetails.Piece(DetailPart.KIND, "7z archive · part 2 of 4")),
            RowDetails.namingSet(pieces, "7z archive · part 2 of 4"),
        )
    }
}
