package dev.niccc2007.filet.browser

import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

/** The folder list's scroll bubble names each row's place in the folder's own order. */
class FolderScrollLabelTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun label(sort: SortSpec, name: String, dir: Boolean = false, size: Long = 0L, mtime: Long = 0L) =
        FolderScrollLabel.of(sort, name, dir, if (dir) "" else name.substringAfterLast('.', ""), size, mtime, utc)

    @Test fun by_name_the_first_letter_folded_and_numbers_under_a_hash() {
        val s = SortSpec(key = SortKey.NAME)
        assertEquals("R", label(s, "report.pdf"))
        assertEquals("R", label(s, "Report.pdf"))
        assertEquals("#", label(s, "2024 taxes.xlsx"))
        assertEquals("#", label(s, "_cache"))
    }

    @Test fun by_date_the_day() {
        // 2026-10-08 12:00 UTC.
        assertEquals("Oct 8 2026", label(SortSpec(key = SortKey.MODIFIED), "a.jpg", mtime = 1_791_460_800_000L))
    }

    @Test fun by_size_the_size_and_unmeasured_folders_say_so() {
        val s = SortSpec(key = SortKey.SIZE)
        assertEquals("4.6 MB", label(s, "song.mp3", size = 4_823_449L))
        assertEquals(FolderScrollLabel.FOLDERS, label(s, "Music", dir = true))
        // Disk map's measured total, when there is one.
        assertEquals("2.0 GB", label(s, "Movies", dir = true, size = 2_147_483_648L))
    }

    @Test fun by_type_the_type() {
        val s = SortSpec(key = SortKey.TYPE)
        assertEquals("PDF", label(s, "a.pdf"))
        assertEquals(FolderScrollLabel.NO_TYPE, label(s, "Makefile"))
        assertEquals(FolderScrollLabel.FOLDERS, label(s, "Docs", dir = true))
        assertEquals(FolderScrollLabel.NO_TYPE, label(s.copy(foldersFirst = false), "Docs", dir = true))
    }

    @Test fun folders_first_follow_their_own_key() {
        val s = SortSpec(key = SortKey.SIZE, foldersFirst = true, folderKey = SortKey.NAME)
        assertEquals("M", label(s, "Music", dir = true))
        assertEquals("4.6 MB", label(s, "song.mp3", size = 4_823_449L))
        // Mixed in with the files, a folder takes the files' key.
        assertEquals(SortKey.SIZE, FolderScrollLabel.keyFor(s.copy(foldersFirst = false), dirLike = true))
    }
}
