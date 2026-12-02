package dev.niccc2007.filet.vfs

import dev.niccc2007.filet.vfs.provider.ArchiveCheck
import dev.niccc2007.filet.vfs.provider.ArchiveChecks
import dev.niccc2007.filet.vfs.provider.ArchiveOptions
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import dev.niccc2007.filet.vfs.provider.ArchiveSource
import dev.niccc2007.filet.vfs.provider.ArchiveWriter
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.provider.PartStyle
import dev.niccc2007.filet.vfs.provider.PartVerdicts
import dev.niccc2007.filet.vfs.provider.SplitEditAsk
import dev.niccc2007.filet.vfs.provider.SplitEditChoice
import dev.niccc2007.filet.vfs.provider.SplitEditHost
import dev.niccc2007.filet.vfs.provider.SplitSink
import dev.niccc2007.filet.vfs.provider.SplitTools
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The split archive tools, run against sets this suite writes, through the real provider: parts
 * known by what part 1 holds, Merge, Split, Check with its damaged files, and a change inside a
 * set (merged first, or rebuilt part by part).
 */
class SplitToolsTest {

    private lateinit var tmp: File
    private lateinit var vfs: Vfs

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-split-" + System.nanoTime())
        check(tmp.mkdirs())
        vfs = Vfs(listOf(ArchiveProvider()))
        ArchiveChecks.dir = File(tmp, ".checks")
    }

    @After fun tearDown() {
        ArchiveChecks.dir = null
        tmp.deleteRecursively()
    }

    private val zip = Archives.ALL.first { it.id == "zip" }

    private fun bytesOf(i: Int, size: Int = 20_000) = ByteArray(size).also { java.util.Random((i * 7919).toLong()).nextBytes(it) }

    private fun sources(count: Int = 3, ext: String = "bin"): List<ArchiveSource> = buildList {
        add(ArchiveSource("data", isDir = true, size = -1L, mtime = 1_700_000_000_000L))
        for (i in 1..count) {
            val bytes = bytesOf(i)
            add(ArchiveSource("data/f$i.$ext", isDir = false, size = bytes.size.toLong(), mtime = 1_700_000_000_000L) { ByteArrayInputStream(bytes) })
        }
    }

    private suspend fun names(archiveFile: File, v: Vfs = vfs): List<String> {
        val root = ArchiveProvider.mount(archiveFile.absolutePath.replace(File.separatorChar, '/'))
        val out = ArrayList<String>()
        suspend fun walk(p: VPath, prefix: String) {
            for (n in v.list(p)) {
                val rel = if (prefix.isEmpty()) n.name else "$prefix/${n.name}"
                if (n.isDir) walk(n.path, rel) else out += rel
            }
        }
        walk(root, "")
        return out.sorted()
    }

    /** A zip of [count] files cut into 16 KB parts named after [setName]; the parts, in order. */
    private suspend fun numberedSet(setName: String, count: Int = 3, partBytes: Long = 16 * 1024): List<File> {
        val whole = File(tmp, "whole-${System.nanoTime()}.zip")
        whole.outputStream().use { ArchiveWriter.writeToStream(zip, it, sources(count)) }
        SplitSink(tmp, setName, partBytes).use { sink -> whole.inputStream().use { it.copyTo(sink) } }
        whole.delete()
        return tmp.listFiles()!!.filter { it.name.startsWith("$setName.") && it.name.removePrefix("$setName.").all(Char::isDigit) }.sortedBy { it.name }
    }

    private fun mount(f: File) = ArchiveProvider.mount(f.absolutePath.replace(File.separatorChar, '/'))

    // ── parts known by what they hold ──

    @Test fun a_set_named_by_numbers_alone_is_an_archive_when_part_1_holds_one() = runTest {
        val parts = numberedSet("photos")
        val v = PartVerdicts.of(parts[1])!!
        assertTrue(v.archive)
        assertEquals("zip", v.formatId)
        assertEquals(2, v.index)
        assertEquals(parts.size, v.total)
        assertEquals("Zip archive · part 2 of ${parts.size}", v.typeLine())
        // And it opens, from any part.
        assertEquals((1..3).map { "data/f$it.bin" }, names(parts[1]))
    }

    @Test fun a_file_that_only_looks_like_a_part_is_not_an_archive() {
        File(tmp, "notes.zip.001").writeText("plain text, not a zip at all, and long enough to sniff".repeat(10))
        File(tmp, "movie.mp4.001").writeText("not a video either".repeat(20))
        assertFalse(PartVerdicts.of(File(tmp, "notes.zip.001"))!!.archive)
        assertFalse(PartVerdicts.of(File(tmp, "movie.mp4.001"))!!.archive)
        // Bytes nobody claims and no archive name: not even a candidate worth listing as a set part.
        assertFalse(PartVerdicts.of(File(tmp, "movie.mp4.001"))!!.incomplete)
    }

    @Test fun every_present_part_of_a_set_with_a_gap_says_which_part_is_missing() = runTest {
        val parts = numberedSet("backup.zip", count = 4)
        assertTrue(parts.size >= 4)
        assertTrue(parts[2].delete())
        val names = tmp.list()!!.toList()
        val all = PartVerdicts.judge(names, head = { File(tmp, it).readBytes().copyOf(264) })
        for (p in parts.filterIndexed { i, _ -> i != 2 }) {
            val v = all[p.name]!!
            assertEquals(listOf(parts[2].name), v.missing)
            assertTrue(v.incomplete)
        }
    }

    // ── merge ──

    @Test fun merge_writes_one_archive_and_keeps_the_parts_unless_asked() = runTest {
        val parts = numberedSet("backup.zip")
        val expected = names(parts.first())
        val set = SplitTools.setOf(parts[1])!!
        assertEquals("backup.zip", set.archiveName)
        val into = File(tmp, SplitTools.freeName(tmp, set.archiveName))
        val r = SplitTools.merge(set, into)
        assertTrue(r.check!!.whole)
        assertEquals(expected, names(into))
        assertTrue(parts.all { it.isFile })
        assertFalse(r.deletedOriginals)
    }

    @Test fun merge_with_the_switch_on_deletes_the_parts_after_the_read_back() = runTest {
        val parts = numberedSet("box.zip")
        val set = SplitTools.setOf(parts.first())!!
        val into = File(tmp, "box.zip")
        assertTrue(SplitTools.merge(set, into, deleteParts = true).deletedOriginals)
        assertTrue(parts.none { it.exists() })
        assertEquals((1..3).map { "data/f$it.bin" }, names(into))
    }

    @Test fun a_merged_zip_volume_set_takes_a_free_name_beside_its_own_final_zip() = runTest {
        ArchiveWriter.writeToFile(zip, File(tmp, "trip.zip"), sources(count = 8), ArchiveOptions(splitBytes = 64 * 1024))
        val set = SplitTools.setOf(File(tmp, "trip.z01"))!!
        assertEquals(PartStyle.ZIP_VOLUMES, set.style)
        val name = SplitTools.freeName(tmp, set.archiveName)
        assertEquals("trip (2).zip", name)
        SplitTools.merge(set, File(tmp, name))
        assertEquals((1..8).map { "data/f$it.bin" }, names(File(tmp, name)))
    }

    @Test fun a_set_with_a_part_missing_is_never_merged_and_the_refusal_names_it() = runTest {
        val parts = numberedSet("gap.zip", count = 4)
        assertTrue(parts[1].delete())
        val set = SplitTools.setOf(parts.first())!!
        val why = set.refusal("merged")!!
        assertTrue(why, why.contains(parts[1].name))
        try {
            SplitTools.merge(set, File(tmp, "gap.zip"))
            throw AssertionError("merged a set with a hole")
        } catch (e: java.io.IOException) {
            assertFalse(File(tmp, "gap.zip").exists())
        }
    }

    // ── split ──

    @Test fun split_cuts_one_archive_into_numbered_parts_that_open_from_any_part() = runTest {
        val whole = File(tmp, "notes.zip")
        whole.outputStream().use { ArchiveWriter.writeToStream(zip, it, sources(3)) }
        val r = SplitTools.split(whole, 16 * 1024, tmp, deleteOriginal = true)
        assertTrue(r.written.size >= 3)
        assertEquals("notes.zip.001", r.written.first().name)
        assertFalse(whole.exists())
        assertEquals((1..3).map { "data/f$it.bin" }, names(r.written[1]))
        assertTrue(r.written.dropLast(1).all { it.length() == 16L * 1024 })
    }

    @Test fun re_split_in_place_replaces_the_old_parts_with_the_new_size() = runTest {
        val parts = numberedSet("again.zip", partBytes = 16 * 1024)
        val r = SplitTools.split(parts.first(), 24 * 1024, tmp, deleteOriginal = true)
        val now = tmp.list()!!.filter { it.startsWith("again.zip.") }.sorted()
        assertEquals(r.written.map { it.name }, now)
        assertTrue(r.written.dropLast(1).all { it.length() == 24L * 1024 })
        assertEquals((1..3).map { "data/f$it.bin" }, names(r.written.first()))
        assertFalse(tmp.list()!!.any { it.endsWith(".filet-rebuild") })
    }

    @Test fun split_without_the_switch_keeps_the_original_and_takes_a_free_set_name() = runTest {
        val parts = numberedSet("keep.zip", partBytes = 16 * 1024)
        val r = SplitTools.split(parts.first(), 24 * 1024, tmp)
        assertTrue(parts.all { it.isFile })
        assertEquals("keep (2).zip.001", r.written.first().name)
    }

    // ── check ──

    /** A zip whose members are stored, so a byte of one can be found and changed. */
    private fun storedZip(file: File, count: Int = 3) {
        ZipOutputStream(file.outputStream()).use { out ->
            for (i in 1..count) {
                val b = bytesOf(i)
                val e = ZipEntry("data/f$i.bin")
                e.method = ZipEntry.STORED
                e.size = b.size.toLong()
                e.compressedSize = b.size.toLong()
                e.crc = CRC32().also { it.update(b) }.value
                out.putNextEntry(e)
                out.write(b)
                out.closeEntry()
            }
        }
    }

    /** Flip one byte in the middle of member [i]'s bytes inside [file]. */
    private fun damage(file: File, i: Int) {
        val all = file.readBytes()
        val needle = bytesOf(i).copyOf(32)
        val at = (0..all.size - needle.size).first { s -> (needle.indices).all { all[s + it] == needle[it] } }
        RandomAccessFile(file, "rw").use { f ->
            f.seek(at + 5000L)
            val b = f.read()
            f.seek(at + 5000L)
            f.write(b xor 0xFF)
        }
    }

    @Test fun check_names_the_one_damaged_file_in_a_zip_and_keeps_it_for_the_listing() = runTest {
        val f = File(tmp, "c.zip")
        storedZip(f)
        assertTrue(ArchiveCheck.run(f).whole)
        damage(f, 2)
        val r = ArchiveCheck.run(f)
        assertEquals(listOf("data/f2.bin"), r.damaged)
        assertEquals(2, r.intact)
        assertEquals(setOf("data/f2.bin"), ArchiveChecks.damagedIn(f))
        // Changed again: the old result no longer describes it.
        f.setLastModified(f.lastModified() + 5000)
        assertEquals(emptySet<String>(), ArchiveChecks.damagedIn(f))
    }

    @Test fun check_names_a_damaged_file_in_a_7z_by_its_checksum() = runTest {
        val seven = Archives.ALL.first { it.id == "7z" }
        val f = File(tmp, "c.7z")
        // Stored members (already-compressed names), so the bytes sit in the file as they are.
        ArchiveWriter.writeToFile(seven, f, sources(3, ext = "jpg"))
        assertTrue(ArchiveCheck.run(f).whole)
        damage(f, 3)
        assertEquals(listOf("data/f3.jpg"), ArchiveCheck.run(f).damaged)
    }

    @Test fun check_of_a_cut_tar_gz_tags_where_the_stream_broke() = runTest {
        val tgz = Archives.ALL.first { it.id == "tar.gz" }
        val f = File(tmp, "c.tar.gz")
        f.outputStream().use { ArchiveWriter.writeToStream(tgz, it, sources(3)) }
        RandomAccessFile(f, "rw").use { it.setLength(it.length() * 6 / 10) }
        val r = ArchiveCheck.run(f)
        assertFalse(r.whole)
        assertNotNull(r.stoppedAt)
        assertTrue(r.damaged.single(), r.damaged.single().startsWith("data/f"))
    }

    @Test fun check_of_a_set_with_a_part_missing_lists_the_part() = runTest {
        ArchiveWriter.writeToFile(zip, File(tmp, "trip.zip"), sources(count = 8), ArchiveOptions(splitBytes = 64 * 1024))
        assertTrue(File(tmp, "trip.z02").delete())
        val r = ArchiveCheck.run(File(tmp, "trip.z01"))
        assertEquals(listOf("trip.z02"), r.missingParts)
        assertTrue(r.damaged.isNotEmpty())
    }

    // ── a change inside a set ──

    private class Answer(val choice: SplitEditChoice?) : SplitEditHost {
        var asked: SplitEditAsk? = null
        var merged: Pair<List<String>, String>? = null
        override suspend fun ask(ask: SplitEditAsk): SplitEditChoice? {
            asked = ask
            return choice
        }
        override fun merged(parts: List<String>, into: String) {
            merged = parts to into
        }
    }

    @Test fun a_rename_inside_a_numbered_set_rebuilds_it_with_the_same_part_size() = runTest {
        val parts = numberedSet("edit.zip")
        val host = Answer(SplitEditChoice.REBUILD)
        val v = Vfs(listOf(ArchiveProvider(splitEdits = host)))
        val root = mount(parts.first())
        v.rename(root.child("data").child("f1.bin"), "one.bin")
        assertEquals("Rename 1 item", host.asked!!.what)
        assertEquals(listOf("data/f2.bin", "data/f3.bin", "data/one.bin"), names(parts.first(), v))
        val now = tmp.listFiles()!!.filter { it.name.startsWith("edit.zip.") }.sortedBy { it.name }
        assertTrue(now.dropLast(1).all { it.length() == 16L * 1024 })
        assertFalse(tmp.list()!!.any { it.endsWith(".filet-rebuild") })
        assertTrue(bytesOf(2).contentEquals(v.openRead(root.child("data").child("f2.bin")).use { it.readBytes() }))
    }

    @Test fun a_delete_inside_a_zip_volume_set_rebuilds_its_volumes() = runTest {
        ArchiveWriter.writeToFile(zip, File(tmp, "vol.zip"), sources(count = 8), ArchiveOptions(splitBytes = 64 * 1024))
        val v = Vfs(listOf(ArchiveProvider(splitEdits = Answer(SplitEditChoice.REBUILD))))
        val root = mount(File(tmp, "vol.z01"))
        v.delete(root.child("data").child("f4.bin"), recursive = false)
        assertEquals((1..8).filter { it != 4 }.map { "data/f$it.bin" }, names(File(tmp, "vol.zip"), v))
        assertTrue(File(tmp, "vol.z01").isFile)
    }

    @Test fun merge_first_makes_the_change_in_the_merged_archive_and_leaves_the_parts() = runTest {
        val parts = numberedSet("first.zip")
        val before = parts.map { it.readBytes().contentHashCode() }
        val host = Answer(SplitEditChoice.MERGE_FIRST)
        val v = Vfs(listOf(ArchiveProvider(splitEdits = host)))
        v.delete(mount(parts.first()).child("data").child("f3.bin"), recursive = false)
        val merged = File(tmp, "first.zip")
        assertEquals(listOf("data/f1.bin", "data/f2.bin"), names(merged, v))
        assertEquals(before, parts.map { it.readBytes().contentHashCode() })
        assertEquals(merged.absoluteFile, File(host.merged!!.second).absoluteFile)
    }

    @Test fun a_change_cancelled_at_the_question_leaves_the_set_as_it_was() = runTest {
        val parts = numberedSet("no.zip")
        val before = parts.map { it.readBytes().contentHashCode() }
        val v = Vfs(listOf(ArchiveProvider(splitEdits = Answer(null))))
        try {
            v.delete(mount(parts.first()).child("data").child("f1.bin"), recursive = false)
            throw AssertionError("a cancelled change went through")
        } catch (e: VfsException.Unsupported) {
            assertTrue(e.what, e.what.contains("Nothing was changed"))
        }
        assertEquals(before, parts.map { it.readBytes().contentHashCode() })
        assertNull(tmp.list()!!.firstOrNull { it == "no.zip" })
    }

    @Test fun a_rar_set_and_a_set_with_a_gap_are_read_only_with_the_reason() = runTest {
        val parts = numberedSet("hole.zip", count = 4)
        assertTrue(parts[1].delete())
        val why = vfs.writeRefusal(mount(parts.first()))!!
        assertTrue(why, why.contains(parts[1].name))
        // A RAR set is refused from its names alone; the bytes need not be a real RAR here.
        File(tmp, "movie.part1.rar").writeBytes(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00))
        File(tmp, "movie.part2.rar").writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(SplitTools.setOf(File(tmp, "movie.part2.rar"))!!.refusal("merged")!!.contains("RAR"))
    }
}
