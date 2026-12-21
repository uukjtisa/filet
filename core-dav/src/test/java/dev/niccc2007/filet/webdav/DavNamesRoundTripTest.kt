package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.DavNames
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.VfsException
import dev.niccc2007.filet.vfs.provider.DeleteRefused
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * A name the phone lists has to come back to the server as the same name, or the phone shows a
 * file it cannot open, rename or delete. The whole trip, against both sides' own code: the
 * server's href, the client reading it, the client's request, the server reading that.
 *
 * Hub f0b080806716de2e: two items on a Windows drive would not delete from the phone. Their
 * names (runs of spaces, parentheses, dots) are the first cases; they survive, and the delete
 * failure was Windows refusing (see the tests at the end).
 */
class DavNamesRoundTripTest {

    private val names = listOf(
        "www.UIndex.org    -    Resident Evil 2026 REPACK 1080p AMZN WEB-DL DDP5 1 Atmos H 264-Kitsune",
        "www.5MovieRulz.company - Ramayana (2026) 720p Telugu DVDScr - x264 - AAC - 1.6GB.mkv",
        "a+b.txt", "100% done.txt", "#1 notes.txt", "what?.txt", "semi;colon,comma.txt",
        "  leading spaces", "trailing.", "tab\there", "naïve café 日本語.txt", "emoji 😀.png",
        "a&b=c.txt", "[brackets] {braces}.txt", "quote's \"double\".txt",
    )

    @Test
    fun `every name survives the server's href and the client's read of it`() {
        for (n in names) {
            val href = DavPath.href("code", "Downloads/$n", isDir = false)
            val read = DavNames.decodeHref(href).trimEnd('/').substringAfterLast('/')
            assertEquals(n, read)
        }
    }

    @Test
    fun `every name the client asks for reaches the server as the same name`() {
        for (n in names) {
            val target = "/" + DavNames.encodePath("/a/code/Downloads/$n")
            val r = DavPath.resolve(target, "code")
            assertTrue("refused: $n", r is DavPath.Resolved.Ok)
            assertEquals("Downloads/$n", (r as DavPath.Resolved.Ok).rel)
        }
    }

    @Test
    fun `a folder's href, read back with its slash, is the same folder`() {
        val n = names.first()
        val href = DavPath.href("code", "Downloads/$n", isDir = true)
        assertEquals(n, DavNames.decodeHref(href).trimEnd('/').substringAfterLast('/'))
    }

    // ── why a delete was refused ──

    @Test
    fun `a file open in another program is a 423 that names it`() {
        val e = VfsException.AccessDenied(VPath.of("local", "/x"),
            DeleteRefused(DeleteRefused.Kind.IN_USE, "Ramayana (2026).mkv", RuntimeException()))
        val a = DavRefusal.of(e)
        assertEquals(423, a.code)
        assertEquals("X-Filet-Reason: in-use; Ramayana%20%282026%29.mkv", a.header)
    }

    @Test
    fun `a move Windows refused says why from the file system's own words`() {
        val held = java.nio.file.FileSystemException("D:\\held.txt", null, "The process cannot access the file because it is being used by another process")
        assertEquals("X-Filet-Reason: in-use; held.txt", DavRefusal.of(VfsException.Io(VPath.of("local", "/x"), held), "held.txt").header)
        val kept = java.nio.file.AccessDeniedException("D:\\DumpStack.log")
        val a = DavRefusal.of(kept, "DumpStack.log")
        assertEquals(403, a.code)
        assertEquals("X-Filet-Reason: denied; DumpStack.log", a.header)
        assertEquals("with no name to give, it stays a 500", 500, DavRefusal.of(kept).code)
    }

    @Test
    fun `a refusal with no reason stays a plain 500`() {
        val a = DavRefusal.of(java.io.IOException("disk on fire"))
        assertEquals(500, a.code)
        assertNull(a.header)
    }

    @Test
    fun `Windows' in-use message is read as in use, and a denial as denied`() {
        val inUse = java.nio.file.FileSystemException("D:\\x.mkv", null,
            "The process cannot access the file because it is being used by another process")
        assertEquals(DeleteRefused.Kind.IN_USE, DeleteRefused.kindOf(inUse))
        assertEquals(DeleteRefused.Kind.DENIED, DeleteRefused.kindOf(java.nio.file.AccessDeniedException("D:\\x")))
        assertEquals(DeleteRefused.Kind.OTHER, DeleteRefused.kindOf(java.io.IOException("odd")))
    }

    private val windows = File.separatorChar == '\\'

    private fun local(f: File) = VPath.of(LocalProvider.SCHEME, f.absolutePath.replace('\\', '/'))

    @Test
    fun `on Windows a read-only file is deleted, as asked`() = runBlocking {
        assumeTrue(windows)
        val f = File.createTempFile("filet-ro-", ".txt").apply { writeText("x") }
        java.nio.file.Files.setAttribute(f.toPath(), "dos:readonly", true)
        LocalProvider(rootDirs = emptyList()).delete(local(f), recursive = false)
        assertFalse(f.exists())
    }

    @Test
    fun `on Windows a file held open is refused as in use, and the server says so`() = runBlocking {
        assumeTrue(windows)
        val dir = java.nio.file.Files.createTempDirectory("filet-busy-").toFile()
        val f = File(dir, "Ramayana (2026).mkv").apply { writeText("x") }
        try {
            // Held the way a torrent client or a player holds it: open, sharing no delete.
            java.nio.file.Files.newByteChannel(
                f.toPath(),
                setOf(java.nio.file.StandardOpenOption.READ, com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE),
            ).use {
                val e = runCatching { LocalProvider(rootDirs = emptyList()).delete(local(dir), recursive = true) }.exceptionOrNull()
                assertTrue(e is VfsException.AccessDenied)
                val a = DavRefusal.of(e!!)
                assertEquals(423, a.code)
                assertTrue(a.header!!.endsWith(DavNames.encodeSegment(f.name)))
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
