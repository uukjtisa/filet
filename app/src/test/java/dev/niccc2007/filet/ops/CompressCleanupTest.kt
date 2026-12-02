package dev.niccc2007.filet.ops

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.provider.CheckReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The originals of a compression go only when the archive read back whole with every file in it. */
class CompressCleanupTest {

    private fun p(s: String) = VPath("file", s)
    private val items = listOf(p("/sdcard/Trips"), p("/sdcard/notes.txt"))
    private fun whole(files: Int) = CheckReport("Trips.zip", files, emptyList())

    @Test fun an_archive_beside_its_originals_can_delete_them() {
        assertNull(CompressCleanup.blocked(items, p("/sdcard"), readable = true))
    }

    @Test fun an_archive_inside_a_folder_being_compressed_cannot() {
        assertNotNull(CompressCleanup.blocked(items, p("/sdcard/Trips"), readable = true))
        assertNotNull(CompressCleanup.blocked(items, p("/sdcard/Trips/2025"), readable = true))
        // A folder that only starts with the same letters is not inside it.
        assertNull(CompressCleanup.blocked(items, p("/sdcard/Trips old"), readable = true))
    }

    @Test fun an_archive_filet_cannot_read_back_cannot() {
        assertNotNull(CompressCleanup.blocked(items, p("/sdcard"), readable = false))
    }

    @Test fun every_file_read_back_whole_deletes() {
        assertEquals(CompressCleanup.Verdict.Delete, CompressCleanup.verdict(null, 0, 12, whole(12)))
    }

    @Test fun every_doubt_keeps() {
        fun kept(v: CompressCleanup.Verdict) = assertTrue("$v", v is CompressCleanup.Verdict.Keep)
        kept(CompressCleanup.verdict("blocked", 0, 12, whole(12)))
        kept(CompressCleanup.verdict(null, 1, 12, whole(12)))
        kept(CompressCleanup.verdict(null, 0, 12, null))
        kept(CompressCleanup.verdict(null, 0, 12, CheckReport("Trips.zip", 0, emptyList(), unreadable = "cut short")))
        kept(CompressCleanup.verdict(null, 0, 12, CheckReport("Trips.zip", 12, listOf("a.jpg"))))
        kept(CompressCleanup.verdict(null, 0, 12, CheckReport("Trips.zip", 12, emptyList(), stoppedAt = "a.jpg")))
        // Behind a password nothing read: not proof the files are in it.
        kept(CompressCleanup.verdict(null, 0, 12, CheckReport("Trips.zip", 12, emptyList(), locked = 12)))
        kept(CompressCleanup.verdict(null, 0, 12, whole(11)))
    }
}
