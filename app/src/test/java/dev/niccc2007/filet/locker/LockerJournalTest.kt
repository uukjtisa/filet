package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.random.Random

/**
 * The index's journal: a change is one short record rather than the whole index written again,
 * and a cut-short or damaged journal never costs a file. See [LockerVault] and [LockerIndex].
 */
class LockerJournalTest {

    private val root: File = Files.createTempDirectory("locker-journal").toFile()
    private val dir = File(root, "locker")
    private val scratch = File(root, "scratch")
    private fun vault() = LockerVault(dir, scratch, rounds = 1000)
    private fun p(s: String) = LockerPaths.of(LockerPaths.MAIN, s)
    private val index = File(dir, "index")
    private val log = File(dir, "index.log")

    @After fun clean() {
        root.deleteRecursively()
    }

    private fun write(fs: LockerProvider, path: String, bytes: ByteArray) = runBlocking {
        fs.openWrite(p(path), append = false).use { it.write(bytes) }
    }

    private fun sealedFiles() = File(dir, "files").list()?.filterNot { it.endsWith(".part") }.orEmpty()

    private fun names(v: LockerVault, folder: String = "/") = v.read { i -> i.children(folder).map { it.name }.sorted() }

    @Test fun `a change appends to the journal and leaves the index as it was`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        val before = index.readBytes()
        val fs = LockerProvider(v)
        repeat(40) { write(fs, "/f$it.jpg", ByteArray(100)) }
        assertArrayEquals("the index is not written again per file", before, index.readBytes())
        assertTrue(log.length() > 0)
        // Forty records, each a few hundred bytes - never forty copies of a growing index.
        assertTrue("journal ${log.length()} bytes", log.length() < 40 * 600)
    }

    @Test fun `what the journal holds is there after the app dies without locking`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        val fs = LockerProvider(v)
        write(fs, "/a.jpg", Random(1).nextBytes(500))
        runBlocking { fs.create(p("/Trips"), isDir = true) }
        write(fs, "/Trips/b.jpg", ByteArray(700))
        runBlocking { fs.rename(p("/a.jpg"), "c.jpg") }
        // No lock: the process is gone with the journal as it was.

        val again = vault()
        assertTrue(again.unlock("pw".toCharArray()))
        again.sweep()
        assertEquals(listOf("Trips", "c.jpg"), names(again))
        assertEquals(listOf("b.jpg"), names(again, "/Trips"))
        assertEquals(2, sealedFiles().size)
        assertEquals(2, again.read { it.count() })
        assertEquals(1200L, again.read { it.bytes() })
        // Folded into the index at the unlock, so the journal starts empty.
        assertFalse(log.isFile)
    }

    @Test fun `a record cut short by the phone dying is dropped, and the rest stand`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        val fs = LockerProvider(v)
        write(fs, "/a.jpg", ByteArray(100))
        write(fs, "/b.jpg", ByteArray(100))
        val whole = log.length()
        // Half of a third record: a length, and fewer bytes than it promises.
        log.appendBytes(byteArrayOf(0, 0, 1, 0) + ByteArray(30))

        val again = vault()
        assertTrue(again.unlock("pw".toCharArray()))
        assertEquals(listOf("a.jpg", "b.jpg"), names(again))
        assertTrue(whole > 0)
    }

    @Test fun `a damaged record in the middle keeps every later file, under Recovered`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        val fs = LockerProvider(v)
        write(fs, "/a.jpg", ByteArray(100))
        val afterFirst = log.length()
        write(fs, "/b.jpg", ByteArray(200))
        write(fs, "/c.jpg", ByteArray(300))
        // One byte of the second record changed.
        RandomAccessFile(log, "rw").use { it.seek(afterFirst + 10); it.write(it.read() xor 0xFF) }

        val again = vault()
        assertTrue(again.unlock("pw".toCharArray()))
        again.sweep()
        assertEquals(listOf("Recovered", "a.jpg"), names(again))
        assertEquals(2, again.read { it.children(LockerVault.RECOVERED).size })
        assertEquals(3, sealedFiles().size)
        assertNotNull(again.takeNotice())
    }

    @Test fun `a journal left from an older index is not applied to a newer one`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        val fs = LockerProvider(v)
        write(fs, "/a.jpg", ByteArray(100))
        val stale = log.readBytes()
        v.lock()
        // The lock folded the journal in. Put the old journal back, as if the phone had died
        // between writing the new index and clearing the journal.
        log.writeBytes(stale)

        val again = vault()
        assertTrue(again.unlock("pw".toCharArray()))
        assertEquals(listOf("a.jpg"), names(again))
        assertEquals(1, again.read { it.count() })
    }

    @Test fun `an index written before the journal still opens, and the next change moves it on`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        val fs = LockerProvider(v)
        write(fs, "/a.jpg", ByteArray(100))
        val key = v.fileKey()!!
        val plain = v.read { it.encode() }
        v.lock()
        // The index as the first Locker wrote it: no generation, the first label.
        index.writeBytes(LockerCrypto.seal(key, plain, "filet-locker-index".toByteArray()))
        log.delete()
        File(dir, "index.bak").delete()

        val again = vault()
        assertTrue(again.unlock("pw".toCharArray()))
        assertEquals(listOf("a.jpg"), names(again))
        write(LockerProvider(again), "/b.jpg", ByteArray(50))
        again.lock()
        val third = vault()
        assertTrue(third.unlock("pw".toCharArray()))
        assertEquals(listOf("a.jpg", "b.jpg"), names(third))
    }

    @Test fun `a long journal is folded into the index on its own`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        val before = index.readBytes()
        v.change { i ->
            repeat(10) { n -> i.put(LockerIndex.Entry("/d$n", dir = true)) }
        }
        val name = "x".repeat(2000)
        // Each record carries a long name, so the journal passes its limit well inside the loop.
        repeat(200) { n -> v.change { it.note(LockerIndex.Event("$name$n", "here", n.toLong(), false)) } }
        assertFalse("the index was folded in", index.readBytes().contentEquals(before))
        assertTrue(log.length() <= LockerVault.LOG_LIMIT)
    }

    @Test fun `two sealed files swapped on disk refuse to open rather than show each other`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        val fs = LockerProvider(v)
        write(fs, "/a.jpg", ByteArray(500) { 1 })
        write(fs, "/b.jpg", ByteArray(500) { 2 })
        val (a, b) = v.read { i -> i.get("/a.jpg")!!.blob to i.get("/b.jpg")!!.blob }
        val files = File(dir, "files")
        val tmp = File(files, "swap")
        File(files, a).renameTo(tmp)
        File(files, b).renameTo(File(files, a))
        tmp.renameTo(File(files, b))
        assertTrue(runCatching { runBlocking { fs.openRead(p("/a.jpg")).use { it.readBytes() } } }.isFailure)
        assertTrue(runCatching { runBlocking { fs.openRead(p("/b.jpg")).use { it.readBytes() } } }.isFailure)
    }
}
