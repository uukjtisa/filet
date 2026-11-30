package dev.niccc2007.filet.vfs.provider

import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/**
 * Archives that are a little broken are read the way 7-Zip and WinRAR read them: past junk in
 * front, up to a cut, around a lost table of contents. The case that started it was a RAR with a
 * web page's PHP warnings in front of it, which opened here as an empty folder.
 */
class ArchiveSalvageTest {

    private lateinit var dir: File

    @Before fun setUp() {
        dir = File(System.getProperty("java.io.tmpdir"), "filet-salvage-" + System.nanoTime()).apply { check(mkdirs()) }
    }

    @After fun tearDown() { dir.deleteRecursively() }

    /** What a download page wrote in front of the archive in the case that was reported. */
    private val junk = ("<br />\n<b>Warning</b>:  Use of undefined constant item_id - assumed 'item_id' in " +
        "<b>/home/site/public_html/get-list-item.php</b> on line <b>6</b><br />\n").toByteArray()

    private val a = Random(1).nextBytes(40_000)
    private val b = Random(2).nextBytes(60_000)

    private fun zipBytes(): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { z ->
            z.putNextEntry(ZipEntry("dir/a.bin")); z.write(a); z.closeEntry()
            z.putNextEntry(ZipEntry("b.bin")); z.write(b); z.closeEntry()
        }
    }.toByteArray()

    private fun tarGzBytes(): ByteArray = ByteArrayOutputStream().also { bytes ->
        TarArchiveOutputStream(GzipCompressorOutputStream(bytes)).use { t ->
            for ((name, body) in listOf("a.bin" to a, "b.bin" to b)) {
                t.putArchiveEntry(TarArchiveEntry(name).apply { size = body.size.toLong() })
                t.write(body)
                t.closeArchiveEntry()
            }
        }
    }.toByteArray()

    private fun write(name: String, bytes: ByteArray) = File(dir, name).apply { writeBytes(bytes) }

    // ── where an archive starts ──

    @Test fun the_start_is_found_past_junk_for_every_signature_and_at_zero_without_it() {
        val zip = zipBytes()
        assertEquals(0, ArchiveStart.find(zip, ArchiveKind.ZIP, "zip"))
        assertEquals(junk.size, ArchiveStart.find(junk + zip, ArchiveKind.ZIP, "zip"))
        val rar = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00) + ByteArray(40)
        // Not on a 16-byte step: libarchive's own self-extractor scan steps by 16 and misses it.
        assertEquals(649, ArchiveStart.find(ByteArray(649) { 'x'.code.toByte() } + rar, ArchiveKind.RAR, "rar"))
        val gz = tarGzBytes()
        assertEquals(junk.size, ArchiveStart.find(junk + gz, ArchiveKind.TAR, "tar.gz"))
        assertNull(ArchiveStart.find(junk, ArchiveKind.SEVEN_ZIP, "7z"))
    }

    // ── zip ──

    @Test fun a_zip_with_junk_in_front_lists_and_opens_every_file() {
        val file = write("site.zip", junk + zipBytes())
        val reader = ZipReader(file)
        assertEquals(setOf("dir/a.bin", "b.bin"), reader.members().filterNot { it.isDir }.map { it.name }.toSet())
        assertArrayEquals(b, reader.open("b.bin")!!.use { it.readBytes() })
    }

    @Test fun a_cut_short_zip_lists_what_came_before_the_cut_and_names_the_broken_file() {
        val whole = zipBytes()
        // Cut inside b.bin: a.bin is whole, b.bin is not, and the table at the end is gone.
        val file = write("cut.zip", whole.copyOf(whole.size - 30_000))
        val listed = ZipReader(file).members().filterNot { it.isDir }.map { it.name }
        assertEquals(listOf("dir/a.bin", "b.bin"), listed)
        val damage = ArchiveDamage.of(file)
        assertNotNull(damage)
        assertEquals(listOf("b.bin"), damage!!.cutShort)
        assertTrue(damage.sentence()!!.contains("b.bin"))
        assertArrayEquals(a, ZipReader(file).open("dir/a.bin")!!.use { it.readBytes() })
    }

    @Test fun a_file_that_is_not_a_zip_at_all_says_so_instead_of_listing_nothing() {
        val file = write("fake.zip", junk)
        try {
            ZipReader(file).members()
            fail("an unreadable zip must not list as empty")
        } catch (e: ArchiveUnreadable) {
            assertTrue(e.message!!.contains("fake.zip"))
        }
    }

    // ── tar.gz ──

    @Test fun a_tar_gz_with_junk_in_front_lists_and_opens_every_file() {
        val file = write("site.tar.gz", junk + tarGzBytes())
        val reader = TarReader(file, Archives.ALL.first { it.id == "tar.gz" })
        assertEquals(listOf("a.bin", "b.bin"), reader.members().map { it.name })
        assertArrayEquals(a, reader.open("a.bin")!!.use { it.readBytes() })
    }

    @Test fun a_cut_short_tar_gz_keeps_the_files_before_the_cut() {
        // Stored so the cut position maps to the content: random bytes do not compress.
        val whole = tarGzBytes()
        val file = write("cut.tar.gz", whole.copyOf(whole.size - 20_000))
        val listed = TarReader(file, Archives.ALL.first { it.id == "tar.gz" }).members().map { it.name }
        assertTrue("got $listed", listed.isNotEmpty() && listed.first() == "a.bin")
        assertNotNull(ArchiveDamage.of(file)?.stopped)
    }

    // ── 7z ──

    @Test fun a_7z_with_junk_in_front_lists_and_opens_every_file() {
        val clean = File(dir, "clean.7z")
        SevenZOutputFile(clean).use { z ->
            for ((name, body) in listOf("a.bin" to a, "b.bin" to b)) {
                val e = z.createArchiveEntry(File(dir, name).apply { writeBytes(body) }, name)
                z.putArchiveEntry(e)
                z.write(body)
                z.closeArchiveEntry()
            }
        }
        val file = write("site.7z", junk + clean.readBytes())
        val reader = SevenZipReader(file)
        assertEquals(setOf("a.bin", "b.bin"), reader.members().map { it.name }.toSet())
        assertArrayEquals(b, reader.open("b.bin")!!.use { it.readBytes() })
        assertEquals(junk.size.toLong(), ArchiveDamage.of(file)?.junk)
    }

    // ── a member broken part way ──

    @Test fun a_read_failure_inside_a_member_names_the_member() {
        val broken = object : java.io.InputStream() {
            var left = 10
            override fun read(): Int = if (left-- > 0) 1 else throw IOException("Unexpected end of ZLIB input stream")
        }
        try {
            DamageAware(broken, "save.bak").use { it.readBytes() }
            fail("should have failed")
        } catch (e: ArchiveUnreadable) {
            assertTrue(e.message!!.startsWith("save.bak"))
        }
    }

    @Test fun recovered_bytes_are_delivered_then_the_member_is_reported() {
        val out = ByteArrayOutputStream()
        try {
            CutShort(byteArrayOf(1, 2, 3).inputStream(), "SGTA50000.bak").use { it.copyTo(out) }
            fail("should have failed")
        } catch (e: ArchiveUnreadable) {
            assertTrue(e.message!!.contains("SGTA50000.bak"))
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), out.toByteArray())
    }

    // ── RAR, as the native side reports it ──

    @Test fun a_rar_listing_keeps_its_entries_its_damage_and_why_it_stopped() {
        val listing = RarNative.listingOf(
            listOf(
                "0\t491448\t1446076800\t-\t118 - Death At Sea/SGTA50000",
                "0\t491448\t1446076800\td\t118 - Death At Sea/SGTA50000.bak",
                "!\t0\t0\t-\tTruncated input file (needed 234289 bytes, only 233702 available)",
            ),
        )
        assertEquals(2, listing.entries.size)
        assertEquals(listOf(false, true), listing.entries.map { it.damaged })
        assertTrue(listing.stopped!!.startsWith("Truncated input file"))
        // A file that never opened is a stop with no entries, not an empty archive.
        val none = RarNative.listingOf(listOf("!\t0\t0\t-\tUnrecognized archive format"))
        assertTrue(none.entries.isEmpty())
        assertEquals("Unrecognized archive format", none.stopped)
    }

    // ── the note ──

    @Test fun the_note_says_what_was_wrong_and_nothing_when_nothing_was() {
        assertNull(ArchiveDamage().sentence())
        val junkOnly = ArchiveDamage(junk = 649).sentence()!!
        assertTrue(junkOnly.contains("649 bytes"))
        assertTrue(!junkOnly.contains("damaged"))
        val cut = ArchiveDamage(junk = 649, stopped = "Truncated", cutShort = listOf("a/x.bak", "y", "z", "w")).sentence()!!
        assertTrue(cut.startsWith("This archive is damaged."))
        assertTrue(cut.contains("x.bak, y and 2 more"))
    }
}
