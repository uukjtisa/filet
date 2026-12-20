package dev.niccc2007.filet.desktop.mount.winfsp

import dev.niccc2007.filet.desktop.HostService
import dev.niccc2007.filet.desktop.mount.DavTarget
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import dev.niccc2007.filet.webdav.DavShare
import dev.niccc2007.filet.webdav.WebDavServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.Collections
import java.util.Random
import kotlin.concurrent.thread

/**
 * The PC's drive, doing what Explorer and other programs do to it, against a real share.
 *
 * Between the two is [Link], which can drop every connection or take none for a while: a phone going
 * off the Wi-Fi and coming back.
 */
class PhoneDriveTest {
    private lateinit var dir: File
    private lateinit var scratch: File
    private lateinit var server: WebDavServer
    private lateinit var link: Link
    private lateinit var client: DavClient
    private lateinit var drive: PhoneDrive
    private val unsent = ArrayList<String>()

    @Before
    fun up() {
        dir = Files.createTempDirectory("filet drive ").toFile()
        scratch = Files.createTempDirectory("filet scratch ").toFile()
        server = WebDavServer(Vfs(listOf(LocalProvider(rootDirs = emptyList()))), rootFor = { null }, onEvent = {})
        server.preferredPort = 0
        server.shares = listOf(
            DavShare(1, "Phone", customRoot = HostService.folderVPath(dir.path).toString(), writable = true, views = false, idleMinutes = 0),
            DavShare(2, "Look", customRoot = HostService.folderVPath(dir.path).toString(), writable = false, views = false, idleMinutes = 0),
        )
        server.start(1)
        server.start(2)
        link = Link(server.port)
        client = DavClient(target(1))
        drive = drive()
    }

    private fun target(id: Long) = DavTarget("127.0.0.1", link.port, false, "/a/", server.state().shares.first { it.share.id == id }.code)
    private fun drive(c: DavClient = client, waitMs: Long = 15_000) =
        PhoneDrive(c, scratch, onUnsent = { name, _ -> unsent += name }, waitMs = waitMs)

    @After
    fun down() {
        drive.shut()
        link.close()
        server.stop()
        dir.deleteRecursively()
        scratch.deleteRecursively()
    }

    // ── what programs do ──

    private fun bytes(n: Int, seed: Long = 7): ByteArray = ByteArray(n).also { Random(seed).nextBytes(it) }

    /** Explorer's copy: the file is made, its size set, its bytes written in order, its time set, closed. */
    private fun copyIn(path: String, data: ByteArray, piece: Int = 1 shl 18, at: (Int) -> Unit = {}) {
        val h = drive.create(path, folder = false)
        drive.resize(h, data.size.toLong(), allocationOnly = false)
        var off = 0
        while (off < data.size) {
            at(off)
            val n = minOf(piece, data.size - off)
            assertEquals(n, drive.write(h, off.toLong(), data.copyOfRange(off, off + n), end = false, constrained = false))
            off += n
        }
        drive.touch(h, 1_700_000_000_000)
        drive.cleanup(h, delete = false)
        drive.close(h)
    }

    private fun readAll(path: String, piece: Int = 1 shl 16): ByteArray {
        val h = drive.open(path, writes = false)
        val out = ByteArray(drive.info(h).size.toInt())
        var at = 0
        while (at < out.size) { val b = drive.read(h, at.toLong(), piece); b.copyInto(out, at); at += b.size }
        drive.close(h)
        return out
    }

    private fun refused(status: Int, block: () -> Unit) {
        try { block() } catch (e: IOException) { assertEquals("%08x".format(status), "%08x".format(Nt.of(e))); return }
        fail("It was let through")
    }

    private fun parts() = dir.walk().filter { it.name.startsWith(".filet") }.map { it.name }.toList()

    // ── copying in ──

    @Test
    fun `a copied file is whole on the phone at its last write, before it is closed`() {
        val data = bytes(3_000_000)
        val h = drive.create("\\a.bin", folder = false)
        drive.resize(h, data.size.toLong(), allocationOnly = false)
        drive.write(h, 0, data, end = false, constrained = false)
        assertArrayEquals(data, File(dir, "a.bin").readBytes())
        drive.close(h)
        assertEquals(emptyList<String>(), parts())
        assertEquals(0, scratch.listFiles()!!.size)
    }

    @Test
    fun `a file larger than everything kept in memory goes through`() {
        val data = bytes(80 shl 20)
        copyIn("\\big.bin", data, piece = 1 shl 20)
        assertArrayEquals(data, File(dir, "big.bin").readBytes())
        assertArrayEquals(data, readAll("\\big.bin"))
    }

    @Test
    fun `pieces that arrive out of order are put in order`() {
        val data = bytes(4 shl 20)
        val h = drive.create("\\o.bin", folder = false)
        drive.resize(h, data.size.toLong(), allocationOnly = false)
        for (i in listOf(1, 0, 3, 2)) drive.write(h, (i shl 20).toLong(), data.copyOfRange(i shl 20, (i + 1) shl 20), end = false, constrained = false)
        drive.close(h)
        assertArrayEquals(data, File(dir, "o.bin").readBytes())
    }

    @Test
    fun `a connection lost in the middle of a file is picked up`() {
        val data = bytes(40 shl 20)
        var cuts = 0
        copyIn("\\c.bin", data, piece = 1 shl 20) { if (it == 10 shl 20 || it == 30 shl 20) { link.cut(); cuts++ } }
        assertEquals(2, cuts)
        assertArrayEquals(data, File(dir, "c.bin").readBytes())
        assertEquals(emptyList<String>(), parts())
    }

    @Test
    fun `a phone gone for seconds in the middle of a file only makes it wait`() {
        val data = bytes(20 shl 20)
        copyIn("\\w.bin", data, piece = 1 shl 20) { if (it == 12 shl 20) { link.away(); thread { Thread.sleep(3_000); link.back() } } }
        assertArrayEquals(data, File(dir, "w.bin").readBytes())
    }

    @Test
    fun `a phone gone between two files of a copy only makes it wait`() {
        copyIn("\\1.bin", bytes(100_000))
        link.away()
        thread { Thread.sleep(3_000); link.back() }
        copyIn("\\2.bin", bytes(100_000, 8))
        assertArrayEquals(bytes(100_000, 8), File(dir, "2.bin").readBytes())
    }

    @Test
    fun `a phone that stays away ends the copy, and the program hears it`() {
        drive = drive(waitMs = 1_500)
        val h = drive.create("\\n.bin", folder = false)
        drive.resize(h, 40L shl 20, allocationOnly = false)
        drive.write(h, 0, bytes(1 shl 20), end = false, constrained = false)
        link.away()
        refused(Nt.UNREACHABLE) { for (i in 1 until 40) drive.write(h, i.toLong() shl 20, bytes(1 shl 20), end = false, constrained = false) }
        drive.close(h)
    }

    @Test
    fun `a file of no known size that is cut goes on`() {
        val data = bytes(40 shl 20)
        val h = drive.create("\\u.bin", folder = false)
        for (i in 0 until 40) {
            if (i == 38) link.cut()
            drive.write(h, (i shl 20).toLong(), data.copyOfRange(i shl 20, (i + 1) shl 20), end = false, constrained = false)
        }
        drive.close(h)
        assertArrayEquals(data, File(dir, "u.bin").readBytes())
    }

    @Test
    fun `a file on its way stays in its folder's list, and its part never shows`() {
        val h = drive.create("\\long.bin", folder = false)
        drive.resize(h, 4L shl 20, allocationOnly = false)
        drive.write(h, 0, bytes(1 shl 20), end = false, constrained = false)
        drive.look()
        val root = drive.open("\\", writes = false)
        assertEquals(listOf("long.bin"), drive.list(root, again = true).map { it.name })
        assertEquals(4L shl 20, drive.info("\\long.bin")!!.size)
    }

    @Test
    fun `an empty file is made`() {
        copyIn("\\empty.txt", ByteArray(0))
        assertEquals(0, File(dir, "empty.txt").length())
        assertTrue(File(dir, "empty.txt").isFile)
    }

    @Test
    fun `a cancelled copy leaves nothing`() {
        val h = drive.create("\\x.bin", folder = false)
        drive.resize(h, 4L shl 20, allocationOnly = false)
        drive.write(h, 0, bytes(1 shl 20), end = false, constrained = false)
        drive.cleanup(h, delete = true)
        drive.close(h)
        Thread.sleep(300)
        assertEquals(emptyList<String>(), dir.list()!!.toList())
        assertNull(drive.info("\\x.bin"))
    }

    @Test
    fun `many files at once`() {
        val bad = Collections.synchronizedList(ArrayList<Throwable>())
        (0 until 8).map { i -> thread { runCatching { for (j in 0 until 12) copyIn("\\f$i-$j.bin", bytes(50_000, i * 100L + j)) }.onFailure { bad += it } } }.forEach { it.join() }
        assertEquals(emptyList<Throwable>(), bad)
        for (i in 0 until 8) for (j in 0 until 12) assertArrayEquals(bytes(50_000, i * 100L + j), File(dir, "f$i-$j.bin").readBytes())
    }

    @Test
    fun `a share that can't be changed refuses the file, not its bytes`() {
        drive = drive(DavClient(target(2)))
        refused(Nt.WRITE_PROTECTED) { drive.create("\\r.txt", folder = false) }
    }

    // ── changing what is there ──

    @Test
    fun `a file written over is the old one until the new one is whole`() {
        File(dir, "s.txt").writeText("the old text")
        val h = drive.open("\\s.txt", writes = true)
        drive.overwrite(h)
        drive.resize(h, 8, allocationOnly = false)
        drive.write(h, 0, "new ".toByteArray(), end = false, constrained = false)
        assertEquals("the old text", File(dir, "s.txt").readText())
        drive.write(h, 4, "text".toByteArray(), end = false, constrained = false)
        drive.close(h)
        assertEquals("new text", File(dir, "s.txt").readText())
    }

    @Test
    fun `the middle of a file is changed in place`() {
        File(dir, "m.txt").writeText("0123456789")
        val h = drive.open("\\m.txt", writes = true)
        drive.write(h, 3, "abc".toByteArray(), end = false, constrained = false)
        drive.write(h, 0, "!".toByteArray(), end = true, constrained = false)
        assertEquals("012abc6789!", String(drive.read(h, 0, 100)))
        assertEquals(11L, drive.info(h).size)
        drive.close(h)
        assertEquals("012abc6789!", File(dir, "m.txt").readText())
    }

    @Test
    fun `a header written last lands at the front`() {
        val data = bytes(3 shl 20)
        val h = drive.create("\\h.bin", folder = false)
        drive.write(h, 0, ByteArray(16), end = false, constrained = false)
        drive.write(h, 16, data.copyOfRange(16, data.size), end = false, constrained = false)
        drive.write(h, 0, data.copyOfRange(0, 16), end = false, constrained = false)
        drive.close(h)
        assertArrayEquals(data, File(dir, "h.bin").readBytes())
        assertEquals(emptyList<String>(), parts())
    }

    @Test
    fun `an edit the phone can't take is kept on this pc`() {
        File(dir, "k.txt").writeText("before")
        drive = drive(waitMs = 1_000)
        val h = drive.open("\\k.txt", writes = true)
        drive.write(h, 0, "AFTER!".toByteArray(), end = false, constrained = false)
        link.away()
        drive.close(h)
        assertEquals(listOf("k.txt"), unsent)
        assertEquals("AFTER!", File(scratch, "unsent/k.txt").readText())
        assertEquals("before", File(dir, "k.txt").readText())
    }

    @Test
    fun `a shorter size cuts the file`() {
        File(dir, "t.txt").writeText("0123456789")
        val h = drive.open("\\t.txt", writes = true)
        drive.resize(h, 4, allocationOnly = false)
        drive.close(h)
        assertEquals("0123", File(dir, "t.txt").readText())
    }

    // ── reading ──

    @Test
    fun `a file is read from anywhere, and over a lost connection`() {
        val data = bytes(12 shl 20)
        File(dir, "r.bin").writeBytes(data)
        val h = drive.open("\\r.bin", writes = false)
        val rnd = Random(3)
        repeat(60) {
            if (it % 20 == 10) link.cut()
            val at = rnd.nextInt(data.size)
            val n = minOf(1 + rnd.nextInt(700_000), data.size - at)
            assertArrayEquals(data.copyOfRange(at, at + n), drive.read(h, at.toLong(), n))
        }
        assertEquals(0, drive.read(h, data.size.toLong(), 10).size)
        drive.close(h)
        assertArrayEquals(data, readAll("\\r.bin"))
    }

    // ── names and folders ──

    @Test
    fun `names are found in any case and listed in order`() {
        File(dir, "Camera").mkdirs()
        File(dir, "Camera/IMG_1.jpg").writeText("x")
        File(dir, "b.txt").writeText("b")
        File(dir, "A.txt").writeText("a")
        assertEquals(1L, drive.info("\\camera\\img_1.JPG")!!.size)
        val root = drive.open("\\", writes = false)
        assertEquals(listOf("A.txt", "b.txt", "Camera"), drive.list(root, again = true).map { it.name })
        assertEquals(Nt.NOT_FOUND, drive.missing("\\nope.txt"))
        assertEquals(Nt.PATH_NOT_FOUND, drive.missing("\\nope\\x.txt"))
    }

    @Test
    fun `a folder is made, and only an empty one can go`() {
        drive.close(drive.create("\\New folder", folder = true))
        assertTrue(File(dir, "New folder").isDirectory)
        copyIn("\\New folder\\a.txt", "hi".toByteArray())
        val h = drive.open("\\New folder", writes = false)
        refused(Nt.NOT_EMPTY) { drive.canDelete(h) }
        val a = drive.open("\\New folder\\a.txt", writes = false)
        drive.canDelete(a)
        drive.cleanup(a, delete = true)
        drive.close(a)
        drive.canDelete(h)
        drive.cleanup(h, delete = true)
        drive.close(h)
        assertFalse(File(dir, "New folder").exists())
    }

    @Test
    fun `a rename moves a file, and replaces one only when told to`() {
        copyIn("\\a.txt", "one".toByteArray())
        copyIn("\\b.txt", "two".toByteArray())
        val h = drive.open("\\a.txt", writes = false)
        refused(Nt.EXISTS) { drive.rename(h, "\\b.txt", replace = false) }
        drive.rename(h, "\\b.txt", replace = true)
        drive.close(h)
        assertEquals("one", File(dir, "b.txt").readText())
        assertFalse(File(dir, "a.txt").exists())
        val again = drive.open("\\b.txt", writes = false)
        drive.rename(again, "\\B.txt", replace = false)
        drive.close(again)
        assertEquals(listOf("B.txt"), dir.list()!!.toList())
    }

    @Test
    fun `a save by way of a temporary file, as editors do it`() {
        File(dir, "doc.txt").writeText("old")
        copyIn("\\doc.tmp", "new words".toByteArray())
        val old = drive.open("\\doc.txt", writes = false)
        drive.rename(old, "\\doc.bak", replace = false)
        drive.close(old)
        val h = drive.open("\\doc.tmp", writes = false)
        drive.rename(h, "\\doc.txt", replace = false)
        drive.close(h)
        assertEquals("new words", File(dir, "doc.txt").readText())
        assertEquals("old", File(dir, "doc.bak").readText())
        assertEquals("new words", String(readAll("\\doc.txt")))
    }

    @Test
    fun `a file open in a renamed folder is still that file`() {
        File(dir, "one").mkdirs()
        File(dir, "one/f.txt").writeText("inside")
        val f = drive.open("\\one\\f.txt", writes = false)
        val d = drive.open("\\one", writes = false)
        drive.rename(d, "\\two", replace = false)
        assertEquals("inside", String(drive.read(f, 0, 20)))
        drive.close(f)
        drive.close(d)
        assertEquals("inside", String(readAll("\\two\\f.txt")))
    }

    // ── the drive ──

    @Test
    fun `the drive has the phone's space`() {
        val s = drive.space()!!
        assertEquals(dir.totalSpace, s.totalBytes)
    }

    @Test
    fun `a drive whose phone moved goes on at its new address`() {
        copyIn("\\a.txt", "one".toByteArray())
        val second = Link(server.port)
        link.away()
        client.target = client.target.copy(port = second.port)
        drive.look()
        assertEquals("one", String(readAll("\\a.txt")))
        second.close()
    }

    @Test
    fun `turning the drive off doesn't wait for a phone that is away`() {
        val h = drive.create("\\z.bin", folder = false)
        drive.resize(h, 8L shl 20, allocationOnly = false)
        drive.write(h, 0, bytes(1 shl 20), end = false, constrained = false)
        link.away()
        val stuck = thread { runCatching { for (i in 1 until 8) drive.write(h, i.toLong() shl 20, bytes(1 shl 20), end = false, constrained = false) } }
        Thread.sleep(700)
        val began = System.currentTimeMillis()
        drive.shut()
        stuck.join()
        assertTrue(System.currentTimeMillis() - began < 6_000)
    }

    @Test
    fun `names windows can't have come back as they were`() {
        for (n in listOf("a:b?.txt", "dot.", "space ", "plain.txt", "q\"<>|*")) {
            val w = DriveNames.toWindows(n)
            assertTrue(w, w.none { it in "\\/:*?\"<>|" } && !w.endsWith(".") && !w.endsWith(" "))
            assertEquals(listOf(n), DriveNames.parts("\\" + w))
        }
    }

    /** A way to the server that can be broken. */
    private class Link(private val to: Int) : AutoCloseable {
        private val door = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int = door.localPort
        @Volatile private var up = true
        private val live = Collections.synchronizedList(ArrayList<Socket>())

        init {
            thread(isDaemon = true) {
                while (true) {
                    val a = try { door.accept() } catch (e: IOException) { return@thread }
                    if (!up) { a.close(); continue }
                    val b = Socket("127.0.0.1", to)
                    live += a; live += b
                    pump(a, b); pump(b, a)
                }
            }
        }

        private fun pump(a: Socket, b: Socket) = thread(isDaemon = true) {
            runCatching { a.getInputStream().copyTo(b.getOutputStream(), 1 shl 16) }
            runCatching { b.shutdownOutput() }
        }

        fun cut() { synchronized(live) { live.forEach { runCatching { it.setSoLinger(true, 0); it.close() } }; live.clear() } }
        fun away() { up = false; cut() }
        fun back() { up = true }
        override fun close() { runCatching { door.close() }; cut() }
    }
}
