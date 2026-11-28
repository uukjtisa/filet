package dev.niccc2007.filet.locker

import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.jobs.OpenWatch
import dev.niccc2007.filet.ops.ExtractOperations
import dev.niccc2007.filet.ops.RangedArchives
import dev.niccc2007.filet.ops.RemoteStaging
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Archives in the Locker: a zip opens where it lies with no plain copy anywhere, a zip inside it
 * and anything else that needs a file are copied only into the Locker's private cache, extracting
 * lands back in the Locker sealed, and a lock leaves nothing of any of it on disk or in memory.
 */
class LockerArchivesTest {

    private val root: File = Files.createTempDirectory("locker-zip").toFile()

    /** Laid out as on the phone, so the paths carry `/cache/locker-open/` as they do there. */
    private val opened = File(root, "cache/locker-open")
    private val shared = File(root, "shared")
    private val vault = LockerVault(File(root, "locker"), opened, rounds = 1000).also { it.create("pw".toCharArray()) }
    private lateinit var vfs: Vfs
    private val ranged = RangedArchives({ vfs }, privateDirOf = { opened }) { File(shared, "remote") }
    private val staging by lazy {
        RemoteStaging(vfs, OpenWatch(JobLedger(), CoroutineScope(Dispatchers.Unconfined)), privateDirOf = { opened }) {
            File(shared, "staged")
        }
    }

    init {
        vfs = Vfs(listOf(ArchiveProvider(ranged = ranged), LockerProvider(vault)))
    }

    @After fun clean() {
        root.deleteRecursively()
    }

    private fun p(s: String) = LockerPaths.of(LockerPaths.MAIN, s)

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
    }.toByteArray()

    private fun put(path: String, bytes: ByteArray) = runBlocking {
        vfs.openWrite(p(path), append = false).use { it.write(bytes) }
    }

    /** A host path as the phone writes one, so the archive's path is the one the app sees. */
    private fun mount(host: File): VPath = ArchiveProvider.mount(host.absolutePath.replace(File.separatorChar, '/'))

    @Test fun `a small zip in the locker opens in place, and only the locker's cache names it`() = runBlocking {
        put("/notes.zip", zip("a.txt" to "alpha".toByteArray(), "b/c.txt" to "gamma".toByteArray()))
        val node = vfs.stat(p("/notes.zip"))!!

        val standIn = ranged.mount(node)
        assertNotNull("a Locker zip of any size is read in place", standIn)
        assertTrue(standIn!!.absolutePath.startsWith(opened.absolutePath))
        assertFalse("nothing in the shared cache", shared.exists())

        val inside = mount(standIn)
        assertEquals(listOf("a.txt", "b"), vfs.list(inside).map { it.name }.sorted())
        assertEquals("alpha", vfs.openRead(inside.child("a.txt")).use { String(it.readBytes()) })
        // A path into it is the Locker's to every store that asks: recents, the logs, the ledger.
        assertTrue(LockerPaths.isPrivate(inside.child("a.txt")))
        assertFalse(LockerPaths.redact("opened " + inside.child("a.txt")).contains("a.txt"))
    }

    @Test fun `a zip inside a locker zip is copied into the locker's cache, never the shared one`() = runBlocking {
        val inner = zip("deep.txt" to "deep".toByteArray())
        put("/outer.zip", zip("inner.zip" to inner))
        val outer = mount(ranged.mount(vfs.stat(p("/outer.zip"))!!)!!)
        val innerNode = vfs.stat(outer.child("inner.zip"))!!

        val copy = staging.stage(innerNode.path, innerNode.size, innerNode.mtime)
        assertNotNull(copy)
        assertTrue(copy!!.absolutePath.startsWith(opened.absolutePath))
        assertFalse("nothing in the shared cache", File(shared, "staged").listFiles().orEmpty().any { it.isFile })
        assertEquals(listOf("deep.txt"), vfs.list(mount(copy)).map { it.name })
    }

    @Test fun `extracting a locker zip into the locker keeps everything sealed there`() = runBlocking {
        put("/photos.zip", zip("one.jpg" to ByteArray(3000) { 1 }, "two.jpg" to ByteArray(5000) { 2 }))
        val archive = mount(ranged.mount(vfs.stat(p("/photos.zip"))!!)!!)
        val ops = ExtractOperations(vfs, JobLedger())
        val plan = ops.plan(archive, p("/"), "photos.zip")
        ops.run(archive, p("/"), plan, "photos.zip")

        // Into the Locker's own list, wrapped or not as the plan chose: both files, whole.
        val landed = vault.read { it.files() }.filter { it.path.endsWith(".jpg") }.associate { it.name to it.size }
        assertEquals(mapOf("one.jpg" to 3000L, "two.jpg" to 5000L), landed)
    }

    @Test fun `a lock empties the locker's cache and drops what was read from its zips`() = runBlocking {
        put("/a.zip", zip("x.txt" to "x".toByteArray()))
        val standIn = ranged.mount(vfs.stat(p("/a.zip"))!!)!!
        assertNotNull(ranged.blocksOf(standIn))
        File(opened, "staged").mkdirs()
        File(opened, "staged/k").writeText("plain bytes")

        vault.lock()
        ranged.forgetPrivate()

        assertFalse("the private cache is gone, stand-ins and copies with it", opened.exists())
        assertNull("nothing reads through a stand-in after a lock", ranged.blocksOf(standIn))
    }
}
