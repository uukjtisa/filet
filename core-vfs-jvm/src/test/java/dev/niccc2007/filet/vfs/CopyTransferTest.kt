package dev.niccc2007.filet.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * A copy that fails or is stopped makes nothing on the other side, and one that is cut tries
 * again, continuing where the other side stands when it can. Against fake providers: what is
 * tested is the copy engine's decisions, not a network.
 */
class CopyTransferTest {

    private val data = ByteArray(1_000_000) { (it * 31 % 251).toByte() }

    /** A source whose reads fail ([failWith]) once [failAfter] bytes of a read have gone, [fails] times. */
    private class Source(val bytes: ByteArray) : Fake("src") {
        var failAfter = Long.MAX_VALUE
        var fails = 0
        var failWith: () -> Exception = { java.net.SocketException("Connection reset") }
        var bytesRead = 0L
        var onRead: (Long) -> Unit = {}
        val offsets = ArrayList<Long>()

        init { files["/a.bin"] = bytes }

        override suspend fun openRead(path: VPath): InputStream = openReadAt(path, 0)

        override suspend fun openReadAt(path: VPath, offset: Long): InputStream {
            offsets += offset
            val all = files[path.path] ?: throw VfsException.NotFound(path)
            val failing = fails > 0
            if (failing) fails--
            return object : InputStream() {
                val inner = ByteArrayInputStream(all, offset.toInt(), all.size - offset.toInt())
                var n = 0L
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (failing && n >= failAfter) throw failWith()
                    val r = inner.read(b, off, minOf(len, 4096))
                    if (r > 0) { n += r; bytesRead += r; onRead(bytesRead) }
                    return r
                }
            }
        }
    }

    /** A destination. [resumable] keeps what a cut write got, as Filet's own server does. */
    private class Dest(val resumable: Boolean, val abortable: Boolean = true) : Fake("dst") {
        val parts = HashMap<String, ByteArrayOutputStream>()
        var aborted = 0
        var closedPartial = 0
        var discarded = 0

        override suspend fun openWriteSized(path: VPath, length: Long, resume: WriteResume?): OutputStream {
            if (!abortable) return openWrite(path, false)
            val key = resume?.key
            val part = if (resumable && key != null) parts.getOrPut(key) { ByteArrayOutputStream() } else ByteArrayOutputStream()
            val start = if (resumable && resume?.ask == true) part.size().toLong() else { part.reset(); 0L }
            val d = this
            return object : OutputStream(), Resumable {
                override val startAt: Long = start
                override fun write(b: Int) = part.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) = part.write(b, off, len)
                override fun close() {
                    if (part.size().toLong() != length) { d.closedPartial++; return }
                    d.files[path.path] = part.toByteArray()
                    if (key != null) d.parts.remove(key)
                }
                override fun abort() { d.aborted++ }
                override fun discard() { d.discarded++; if (key != null) d.parts.remove(key) }
            }
        }
    }

    private fun vfs(src: Source, dst: Dest) = Vfs(listOf(src, dst))
    private val from = VPath.of("src", "/a.bin")
    private val into = VPath.of("dst", "/")

    @Test
    fun `a copy that hits a refusal makes nothing, and its stream is dropped, not closed`() = runBlocking {
        val src = Source(data).apply { failAfter = 500_000; fails = 99; failWith = { java.io.IOException("Input/output error") } }
        val dst = Dest(resumable = false)
        val r = runCatching { vfs(src, dst).copy(from, into) }
        assertTrue(r.isFailure)
        assertEquals(1, dst.aborted)
        assertEquals(0, dst.closedPartial)
        assertNull(dst.files["/a.bin"])
    }

    @Test
    fun `a dropped connection is tried again and the file arrives whole`() = runBlocking {
        val src = Source(data).apply { failAfter = 300_000; fails = 1 }
        val dst = Dest(resumable = false)
        var last = 0L
        vfs(src, dst).copy(from, into) { last = it.done }
        assertArrayEquals(data, dst.files["/a.bin"])
        assertEquals(data.size.toLong(), last)
        assertEquals(listOf(0L, 0L), src.offsets)
    }

    @Test
    fun `a cut write to a side that keeps it continues where that side stands`() = runBlocking {
        val src = Source(data).apply { failAfter = 600_000; fails = 1 }
        val dst = Dest(resumable = true)
        var last = 0L
        vfs(src, dst).copy(from, into) { last = it.done }
        assertArrayEquals(data, dst.files["/a.bin"])
        assertEquals(data.size.toLong(), last)
        // The second try read from where the first stopped, not from the start.
        assertEquals(2, src.offsets.size)
        assertTrue(src.offsets[1] >= 600_000)
        assertTrue(src.bytesRead < data.size * 2)
    }

    @Test
    fun `a copy that gives up tells the other side to throw its part away`() = runBlocking {
        val src = Source(data).apply { failAfter = 200_000; fails = 99; failWith = { java.io.IOException("Input/output error") } }
        val dst = Dest(resumable = true)
        runCatching { vfs(src, dst).copy(from, into) }
        assertEquals(1, dst.discarded)
        assertTrue(dst.parts.isEmpty())
        assertNull(dst.files["/a.bin"])
    }

    @Test
    fun `a stopped copy makes nothing and throws its part away`() = runBlocking {
        val dst = Dest(resumable = true)
        lateinit var job: kotlinx.coroutines.Deferred<VNode>
        val src = Source(data).apply { onRead = { if (it >= 400_000) job.cancel() } }
        job = async(Dispatchers.Default) { vfs(src, dst).copy(from, into) }
        try {
            job.await()
            fail("the copy should have been stopped")
        } catch (_: kotlinx.coroutines.CancellationException) {
        }
        assertEquals(1, dst.aborted)
        assertEquals(1, dst.discarded)
        assertNull(dst.files["/a.bin"])
    }

    @Test
    fun `a destination with no abort still leaves nothing behind`() = runBlocking {
        val src = Source(data).apply { failAfter = 500_000; fails = 99; failWith = { java.io.IOException("Input/output error") } }
        val dst = Dest(resumable = false, abortable = false)
        runCatching { vfs(src, dst).copy(from, into) }
        assertNull(dst.files["/a.bin"])
        assertFalse(dst.files.keys.any { it != "/" })
    }

    /** An in-memory backend: files by path, one root folder. */
    private abstract class Fake(override val scheme: String) : FileSystemProvider {
        val files = HashMap<String, ByteArray>()
        override val capabilities = setOf(Capability.READ, Capability.WRITE, Capability.DELETE)
        override val sizing = Sizing.LOCAL
        override suspend fun roots() = listOf(VNode(VPath.of(scheme, "/"), isDir = true, size = -1, mtime = 0))
        override suspend fun list(path: VPath) = files.keys.map { VNode(VPath.of(scheme, it), false, files[it]!!.size.toLong(), 0) }
        override suspend fun stat(path: VPath): VNode? = when {
            path.path == "/" -> VNode(path, isDir = true, size = -1, mtime = 0)
            files.containsKey(path.path) -> VNode(path, isDir = false, size = files[path.path]!!.size.toLong(), mtime = 0)
            else -> null
        }
        override suspend fun openRead(path: VPath): InputStream = ByteArrayInputStream(files[path.path] ?: throw VfsException.NotFound(path))
        override suspend fun openWrite(path: VPath, append: Boolean): OutputStream {
            val d = this
            return object : ByteArrayOutputStream() {
                override fun close() { d.files[path.path] = toByteArray() }
            }
        }
        override suspend fun create(path: VPath, isDir: Boolean): VNode = throw VfsException.Unsupported("create")
        override suspend fun delete(path: VPath, recursive: Boolean) { files.remove(path.path) }
        override suspend fun rename(path: VPath, newName: String): VNode = throw VfsException.Unsupported("rename")
    }
}
