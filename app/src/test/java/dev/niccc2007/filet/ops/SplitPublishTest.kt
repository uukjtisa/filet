package dev.niccc2007.filet.ops

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.ArchiveOptions
import dev.niccc2007.filet.vfs.provider.ArchiveSource
import dev.niccc2007.filet.vfs.provider.ArchiveWriter
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import kotlin.random.Random

/**
 * A split archive arrives whole: every part, in the folder it was asked for, and nothing left in
 * scratch. The zip case is the one that shipped broken, publishing only the last volume.
 */
class SplitPublishTest {

    private lateinit var tmp: File
    private lateinit var scratch: File
    private lateinit var out: File
    private lateinit var vfs: Vfs

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-split-" + System.nanoTime())
        scratch = File(tmp, "scratch").apply { check(mkdirs()) }
        out = File(tmp, "out").apply { check(mkdirs()) }
        vfs = Vfs(listOf(LocalProvider(listOf(tmp))))
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun local(f: File): VPath = VPath.of("local", f.absolutePath.replace(File.separatorChar, '/'))

    @Test
    fun `every zip volume is published, the zip last, and scratch is emptied`() = runTest {
        // Random bytes do not deflate, so 200 KB at 64 KB a volume is four parts.
        val body = Random(7).nextBytes(200 * 1024)
        val built = File(scratch, "backup.zip")
        ArchiveWriter.writeToFile(
            Archives.ALL.first { it.id == "zip" }, built,
            listOf(ArchiveSource("data.bin", isDir = false, size = body.size.toLong(), mtime = 0L) { ByteArrayInputStream(body) }),
            ArchiveOptions(splitBytes = 65_536L),
        )
        val madeInScratch = scratch.list()!!.sorted()
        assertTrue("zip4j should have written volumes: $madeInScratch", madeInScratch.size > 1)

        val parts = SplitPublish(vfs)
        parts.zipVolumes(local(built), local(File(out, "backup.zip")))
        assertEquals(madeInScratch, out.list()!!.sorted())
        for (name in madeInScratch) assertArrayEquals(name, File(scratch, name).readBytes(), File(out, name).readBytes())

        parts.dropZipScratch(local(built))
        assertEquals(emptyList<String>(), scratch.list()!!.toList())
    }

    @Test
    fun `volumes built under a scratch name are published under the destination's name`() = runTest {
        // Bug identified here: scratch names the set `build-backup.zip`, so its volumes were
        // `build-backup.z01`..., and they arrived under those names. `backup.zip` then had no
        // volumes beside it and opened as an empty folder.
        val body = Random(11).nextBytes(200 * 1024)
        val built = File(scratch, "build-backup.zip")
        ArchiveWriter.writeToFile(
            Archives.ALL.first { it.id == "zip" }, built,
            listOf(ArchiveSource("data.bin", isDir = false, size = body.size.toLong(), mtime = 0L) { ByteArrayInputStream(body) }),
            ArchiveOptions(splitBytes = 65_536L),
        )
        val volumes = scratch.list()!!.filter { it != "build-backup.zip" }.sorted()
        assertTrue("zip4j should have written volumes: $volumes", volumes.isNotEmpty())

        SplitPublish(vfs).zipVolumes(local(built), local(File(out, "backup.zip")))
        val expected = volumes.map { it.removePrefix("build-") } + "backup.zip"
        assertEquals(expected.sorted(), out.list()!!.sorted())
        for (name in volumes) {
            assertArrayEquals(name, File(scratch, name).readBytes(), File(out, name.removePrefix("build-")).readBytes())
        }
        assertArrayEquals(built.readBytes(), File(out, "backup.zip").readBytes())
    }

    @Test
    fun `a numbered split is cut at the part size and joins back exactly`() = runTest {
        val body = Random(3).nextBytes(3500)
        SplitPublish(vfs).numbered(local(File(out, "backup.tar.gz")), 1000L, 3) { it.write(body) }
        val names = out.list()!!.sorted()
        assertEquals(listOf("backup.tar.gz.001", "backup.tar.gz.002", "backup.tar.gz.003", "backup.tar.gz.004"), names)
        assertEquals(listOf(1000L, 1000L, 1000L, 500L), names.map { File(out, it).length() })
        assertArrayEquals(body, names.map { File(out, it).readBytes() }.reduce { a, b -> a + b })
    }

    @Test
    fun `an earlier set by the same name is refused, not overwritten`() = runTest {
        File(out, "backup.7z.001").writeText("old")
        try {
            SplitPublish(vfs).numbered(local(File(out, "backup.7z")), 1000L, 3) { it.write(ByteArray(10)) }
            fail("should have refused")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("backup.7z.001"))
        }
        assertEquals("old", File(out, "backup.7z.001").readText())
        assertEquals(listOf("backup.7z.001"), out.list()!!.toList())
    }

    @Test
    fun `abandoning removes every part written`() = runTest {
        val parts = SplitPublish(vfs)
        try {
            parts.numbered(local(File(out, "big.tar")), 1000L, 3) {
                it.write(ByteArray(2500))
                throw IOException("disk full")
            }
        } catch (_: IOException) {
        }
        assertTrue(out.list()!!.isNotEmpty())
        parts.abandon()
        assertFalse(out.list()!!.any { it.startsWith("big.tar") })
    }
}
