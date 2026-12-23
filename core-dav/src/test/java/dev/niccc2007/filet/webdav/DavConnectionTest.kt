package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.net.Socket
import java.nio.file.Files

/**
 * What a PC's connections go through in a long copy, against the real server.
 *
 * Windows keeps connections open between files, reuses some and forgets the rest, and stops sending
 * for seconds at a time while it reads its own disk. Each of these ended a copy with "the drive is
 * unreachable" when the server took it for a client that had gone.
 */
class DavConnectionTest {
    private val dir: File = Files.createTempDirectory("filet connection ").toFile()
    private var server: WebDavServer? = null
    private val open = ArrayList<Wire>()

    @After
    fun down() {
        open.forEach { runCatching { it.socket.close() } }
        server?.stop()
        dir.deleteRecursively()
    }

    private fun up(limits: WebDavServer.Limits): WebDavServer =
        WebDavServer(Vfs(listOf(LocalProvider(rootDirs = emptyList()))), rootFor = { null }, onEvent = {}, limits = limits).also {
            it.preferredPort = 0
            it.shares = listOf(DavShare(1, "Test", customRoot = VPath.of(LocalProvider.SCHEME, dir.path.replace('\\', '/')).toString(), writable = true, views = false, idleMinutes = 0))
            it.start(1)
            server = it
        }

    /** One kept connection, written to by hand so it can pause anywhere. */
    private inner class Wire(s: WebDavServer) {
        val socket = Socket("127.0.0.1", s.port).apply { soTimeout = 10_000 }
        val base = "/a/${s.state().shares.first().code}/"
        private val input = socket.getInputStream().buffered()

        fun send(text: String) { socket.getOutputStream().apply { write(text.toByteArray()); flush() } }

        /** The last answer's header lines. */
        var heads: List<String> = emptyList()

        /** The status of the next answer, its body skipped; null when the connection is gone. */
        fun answer(): Int? = runCatching {
            val lines = ArrayList<String>()
            while (true) {
                val b = StringBuilder()
                while (true) { val c = input.read(); if (c < 0) return null; if (c == '\n'.code) break; b.append(c.toChar()) }
                val line = b.toString().trimEnd('\r')
                if (line.isEmpty()) break
                lines += line
            }
            heads = lines
            val length = lines.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
            repeat(length) { input.read() }
            lines.first().split(' ')[1].toInt()
        }.getOrNull()

        fun options(): Int? { send("OPTIONS $base HTTP/1.1\r\nHost: x\r\n\r\n"); return answer() }
    }

    private fun wire(s: WebDavServer) = Wire(s).also { open += it }

    @Test
    fun `an upload that pauses on a reused connection goes on`() {
        val s = up(WebDavServer.Limits(requestMs = 5_000, idleMs = 300))
        val w = wire(s)
        assertEquals(200, w.options())
        w.send("PUT ${w.base}a.txt HTTP/1.1\r\nHost: x\r\nContent-Length: 10\r\n\r\n01234")
        Thread.sleep(1_000)
        w.send("56789")
        assertEquals(201, w.answer())
        assertEquals("0123456789", File(dir, "a.txt").readText())
    }

    @Test
    fun `a new connection is taken while old quiet ones fill every place`() {
        val s = up(WebDavServer.Limits(idleMs = 30_000, connections = 4))
        val quiet = List(4) { wire(s).also { w -> assertEquals(200, w.options()) } }
        assertEquals(200, wire(s).options())
        // The one that had been quiet the longest made room, and only that one.
        assertEquals(null, quiet[0].options())
        assertEquals(200, quiet[3].options())
    }

    @Test
    fun `an upload is never the one that makes room`() {
        val s = up(WebDavServer.Limits(idleMs = 30_000, connections = 2))
        val up = wire(s)
        up.send("PUT ${up.base}b.txt HTTP/1.1\r\nHost: x\r\nContent-Length: 4\r\n\r\n01")
        Thread.sleep(200)
        assertEquals(200, wire(s).options())
        assertEquals(200, wire(s).options())
        up.send("23")
        assertEquals(201, up.answer())
    }

    @Test
    fun `an upload of no known size is continued from where it was cut`() {
        val s = up(WebDavServer.Limits())
        val first = wire(s)
        first.send("PUT ${first.base}c.txt HTTP/1.1\r\nHost: x\r\nX-Filet-Upload: 00112233445566778899aabbccddeeff\r\nTransfer-Encoding: chunked\r\n\r\n5\r\n01234\r\n")
        // Waited for, not guessed at: on a busy machine the first half took longer than any fixed pause.
        val until = System.nanoTime() + 10_000_000_000L
        while (dir.listFiles().orEmpty().none { it.length() == 5L } && System.nanoTime() < until) {
            if (!first.socket.isClosed) { Thread.sleep(300); first.socket.close() }
            Thread.sleep(20)
        }
        if (!first.socket.isClosed) first.socket.close()
        Thread.sleep(300)
        val again = wire(s)
        again.send("PUT ${again.base}c.txt HTTP/1.1\r\nHost: x\r\nX-Filet-Upload: 00112233445566778899aabbccddeeff\r\nTransfer-Encoding: chunked\r\nContent-Range: bytes 5-*/*\r\n\r\n5\r\n56789\r\n0\r\n\r\n")
        assertEquals(201, again.answer())
        assertEquals("0123456789", File(dir, "c.txt").readText())
    }

    @Test
    fun `an upload cut with its size unknown leaves the file that was there`() {
        val s = up(WebDavServer.Limits())
        File(dir, "d.txt").writeText("the good one")
        val w = wire(s)
        w.send("PUT ${w.base}d.txt HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n5\r\n01234\r\n")
        Thread.sleep(300)
        w.socket.close()
        Thread.sleep(500)
        assertEquals("the good one", File(dir, "d.txt").readText())
        assertEquals(listOf("d.txt"), dir.list()!!.toList())
    }

    @Test
    fun `stopping the share closes the connections that are only being kept`() {
        val s = up(WebDavServer.Limits())
        val w = wire(s)
        assertEquals(200, w.options())
        s.stop()
        val began = System.currentTimeMillis()
        assertEquals(null, w.answer())
        assertEquals(true, System.currentTimeMillis() - began < 2_000)
    }

    @Test
    fun `a move onto a taken name replaces it with Overwrite T, refuses with F, and a case change never deletes the file`() {
        val s = up(WebDavServer.Limits())
        val w = wire(s)
        File(dir, "b.txt").writeText("hello")
        File(dir, "c.txt").writeText("again")
        fun move(from: String, to: String, overwrite: String?): Int? {
            val o = overwrite?.let { "Overwrite: $it\r\n" } ?: ""
            w.send("MOVE ${w.base}$from HTTP/1.1\r\nHost: x\r\nDestination: http://x${w.base}$to\r\n${o}Content-Length: 0\r\n\r\n")
            return w.answer()
        }
        assertEquals(412, move("c.txt", "b.txt", "F"))
        assertEquals("hello", File(dir, "b.txt").readText())
        // A program saving by writing a new file and renaming it over the old one.
        assertEquals(204, move("c.txt", "b.txt", "T"))
        assertEquals("again", File(dir, "b.txt").readText())
        assertEquals(listOf("b.txt"), dir.list()!!.sorted())
        // A change of case alone names the same file on a phone's storage: whatever the move answers, it is never deleted.
        move("b.txt", "B.txt", null)
        assertEquals("again", File(dir, dir.list()!!.single()).readText())
    }

    @Test
    fun `a move of a file another program holds says so and leaves no copy behind`() {
        org.junit.Assume.assumeTrue("Windows keeps an open file from being renamed", System.getProperty("os.name").startsWith("Windows"))
        val s = up(WebDavServer.Limits())
        val w = wire(s)
        val held = File(dir, "held.txt").apply { writeText("held") }
        // Opened as a player or a torrent client opens it: others may read it, nobody may rename or delete it.
        java.io.RandomAccessFile(held, "r").use {
            w.send("MOVE ${w.base}held.txt HTTP/1.1\r\nHost: x\r\nDestination: http://x${w.base}moved.txt\r\nOverwrite: F\r\nContent-Length: 0\r\n\r\n")
            assertEquals(423, w.answer())
            assertEquals(true, w.heads.any { it.startsWith("X-Filet-Reason: in-use; held.txt") })
        }
        assertEquals("held", held.readText())
        assertEquals("no copy made and left", false, File(dir, "moved.txt").exists())
    }
}
