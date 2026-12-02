package dev.niccc2007.filet.index

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `type:archive` and split archive parts: a part counts by part 1's bytes, not by its name. The
 * bytes are stubbed through [QueryEval.partArchive], which reads the disk in the app.
 */
class PartTypeTest {

    private class Row(override val name: String) : Candidate {
        override val size: Long = 0
        override val mtime: Long = 0
        override val isDir: Boolean = false
        override val pathText: String = "/storage/emulated/0/Download/$name"
        override val extension: String get() = name.substringAfterLast('.', "").lowercase()
    }

    private val real = QueryEval.partArchive

    @After fun restore() {
        QueryEval.partArchive = real
    }

    private fun archive(name: String) = QueryEval.matches(QueryParser.parse("type:archive").root, Row(name), 0)

    @Test fun a_bare_numbered_part_holding_archive_bytes_is_an_archive() {
        QueryEval.partArchive = { p -> p.endsWith("photos.001") }
        assertTrue(archive("photos.001"))
    }

    @Test fun a_renamed_file_that_only_looks_like_a_part_is_not() {
        QueryEval.partArchive = { false }
        assertFalse(archive("notes.zip.001"))
    }

    @Test fun a_part_that_cannot_be_read_here_falls_back_on_its_name() {
        QueryEval.partArchive = { null }
        assertTrue(archive("backup.7z.002"))
        assertFalse(archive("clip.001"))
    }

    @Test fun ordinary_archives_and_other_files_are_decided_as_before() {
        QueryEval.partArchive = { error("not a part, never asked") }
        assertTrue(archive("a.zip"))
        assertFalse(archive("a.3gp"))
        assertFalse(archive("a.txt"))
    }
}
