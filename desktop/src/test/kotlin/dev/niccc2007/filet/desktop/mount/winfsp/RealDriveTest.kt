package dev.niccc2007.filet.desktop.mount.winfsp

import dev.niccc2007.filet.desktop.HostService
import dev.niccc2007.filet.desktop.mount.DavTarget
import dev.niccc2007.filet.desktop.mount.DriveLetters
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import dev.niccc2007.filet.webdav.DavShare
import dev.niccc2007.filet.webdav.WebDavServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Random
import java.util.concurrent.TimeUnit

/**
 * A real drive letter on this PC, used by real Windows programs. Skipped where WinFsp isn't
 * installed, so it runs on a developer's PC and not in CI.
 */
class RealDriveTest {
    private lateinit var dir: File
    private lateinit var scratch: File
    private lateinit var server: WebDavServer
    private lateinit var drives: FiletDrives
    private lateinit var drive: File

    @Before
    fun up() {
        assumeTrue(WinFsp.load() != null)
        dir = Files.createTempDirectory("filet real ").toFile()
        scratch = Files.createTempDirectory("filet scratch ").toFile()
        server = WebDavServer(Vfs(listOf(LocalProvider(rootDirs = emptyList()))), rootFor = { null }, onEvent = {})
        server.preferredPort = 0
        server.shares = listOf(DavShare(1, "Phone", customRoot = HostService.folderVPath(dir.path).toString(), writable = true, views = false, idleMinutes = 0))
        server.start(1)
        drives = FiletDrives(scratch)
        val letter = DriveLetters.pick(File.listRoots().mapNotNull { DriveLetters.letterOf(it.path) }.toSet())!!
        val r = drives.mount(DavTarget("127.0.0.1", server.port, false, "/a/", server.state().shares.first().code), "Filet test", letter)
        assertEquals(MountResult.Ok("$letter:"), r)
        drive = File("$letter:\\")
    }

    @After
    fun down() {
        if (!::drives.isInitialized) return
        drives.close()
        assertFalse(drive.exists())
        server.stop()
        dir.deleteRecursively()
        scratch.deleteRecursively()
    }

    private fun run(vararg command: String): Pair<Int, String> {
        val p = ProcessBuilder(*command).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(120, TimeUnit.SECONDS))
        return p.exitValue() to text
    }

    private fun bytes(n: Int, seed: Long = 5) = ByteArray(n).also { Random(seed).nextBytes(it) }

    @Test
    fun `the drive has the phone's space and not this pc's`() {
        assertEquals(dir.totalSpace, drive.totalSpace)
        assertTrue(drive.usableSpace > 0)
    }

    @Test
    fun `windows' own copy puts a file on the phone and reads it back`() {
        val from = File(scratch, "from.bin").apply { writeBytes(bytes(90 shl 20)) }
        Files.copy(from.toPath(), File(drive, "to.bin").toPath())
        assertArrayEquals(from.readBytes(), File(dir, "to.bin").readBytes())
        val back = File(scratch, "back.bin")
        Files.copy(File(drive, "to.bin").toPath(), back.toPath())
        assertArrayEquals(from.readBytes(), back.readBytes())
    }

    @Test
    fun `a tree is copied with robocopy and cmd, then removed`() {
        val tree = File(scratch, "tree")
        for (i in 0 until 5) for (j in 0 until 20) File(tree, "d$i/f$j.txt").apply { parentFile.mkdirs(); writeBytes(bytes(i * 1000 + j, j.toLong())) }
        val (code, text) = run("robocopy", tree.path, File(drive, "tree").path, "/E", "/R:0", "/MT:8", "/COPY:DAT")
        assertTrue(text, code < 8)
        for (f in tree.walk().filter { it.isFile }) assertArrayEquals(f.readBytes(), File(dir, "tree/" + f.relativeTo(tree).path).readBytes())
        assertEquals(0, run("cmd", "/c", "copy", "/b", File(tree, "d4/f19.txt").path, File(drive, "one.txt").path).first)
        assertEquals(4019, File(dir, "one.txt").length())
        assertEquals(0, run("cmd", "/c", "rd", "/s", "/q", File(drive, "tree").path).first)
        assertFalse(File(dir, "tree").exists())
    }

    @Test
    fun `files are renamed, replaced, edited in place and listed`() {
        File(drive, "a.txt").writeText("hello")
        Files.move(File(drive, "a.txt").toPath(), File(drive, "b.txt").toPath())
        assertEquals("hello", File(dir, "b.txt").readText())
        File(drive, "c.txt").writeText("again")
        Files.move(File(drive, "c.txt").toPath(), File(drive, "b.txt").toPath(), StandardCopyOption.REPLACE_EXISTING)
        assertEquals("again", File(dir, "b.txt").readText())
        RandomAccessFile(File(drive, "b.txt"), "rw").use { it.seek(2); it.write("!!".toByteArray()); it.seek(5); it.write(" more".toByteArray()) }
        assertEquals("ag!!n more", File(dir, "b.txt").readText())
        File(drive, "b.txt").appendText(".")
        assertEquals("ag!!n more.", File(dir, "b.txt").readText())
        for (i in 0 until 600) File(dir, "n$i").writeText("")
        // 6 seconds for windows to notice a drive
        Thread.sleep(6_000)
        assertEquals(601, drive.list()!!.size)
    }

    @Test
    fun `notepad's kind of save, through a mapped file`() {
        val f = File(drive, "map.txt").apply { writeText("0123456789") }
        java.nio.channels.FileChannel.open(f.toPath(), java.nio.file.StandardOpenOption.READ, java.nio.file.StandardOpenOption.WRITE).use { c ->
            val m = c.map(java.nio.channels.FileChannel.MapMode.READ_WRITE, 0, 10)
            m.put(3, 'X'.code.toByte())
            m.force()
        }
        // The last pages of a mapped file can be written a moment after it is closed.
        val until = System.currentTimeMillis() + 15_000
        while (File(dir, "map.txt").readText() != "012X456789" && System.currentTimeMillis() < until) Thread.sleep(200)
        assertEquals("012X456789", File(dir, "map.txt").readText())
    }
}
