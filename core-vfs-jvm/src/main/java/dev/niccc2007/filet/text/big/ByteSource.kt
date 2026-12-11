package dev.niccc2007.filet.text.big

import java.io.File
import java.io.RandomAccessFile

/**
 * A file as byte ranges: what big-file mode reads instead of the whole file.
 *
 * Decision: the editor never holds a file over its limit in memory. It asks for the bytes on
 * screen, the bytes a search is passing over, or the bytes a save is copying, and nothing else.
 * Every storage Filet edits on (the phone, a network drive, an archive's temporary copy, the
 * Locker) is one of these, so the engine above it has one way to read.
 *
 * [stamp] is how a change made by something else is noticed: it is taken when the file is
 * opened and compared before every read the editor relies on and before a save. A file that
 * changed under the editor stops it, because the pieces the editor has not read yet point into a
 * file that is no longer the one it opened.
 */
interface ByteSource {
    /** The size in bytes when it was opened. */
    val size: Long

    /** Reads up to [len] bytes at [offset] into [dst] from [dstOff]; how many were read (0 at the end). */
    fun read(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int

    /** What the file is now: its size and time (or a server's tag). Equal stamps, same file. */
    fun stamp(): String

    /** Releases what reading holds open. Reading after this is an error. */
    fun close() {}
}

/** Reads exactly [len] bytes at [offset], or fewer only at the end of the source. */
fun ByteSource.readFully(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
    var done = 0
    while (done < len) {
        val n = read(offset + done, dst, dstOff + done, len - done)
        if (n <= 0) break
        done += n
    }
    return done
}

/** A source held in memory: tests, and the added text of an edit. */
class MemorySource(private val bytes: ByteArray, private val tag: String = "mem") : ByteSource {
    override val size: Long get() = bytes.size.toLong()
    override fun read(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
        if (offset >= bytes.size) return 0
        val n = minOf(len.toLong(), bytes.size - offset).toInt()
        System.arraycopy(bytes, offset.toInt(), dst, dstOff, n)
        return n
    }
    override fun stamp(): String = "$tag:${bytes.size}"
}

/**
 * A local file, read through one open handle. Local storage, a card, a USB drive, and the
 * temporary copy an archive's file is unpacked to are all this.
 */
class FileSource(private val file: File) : ByteSource {
    /** By path, for callers above the providers, which never hold a `java.io.File`. */
    constructor(path: String) : this(File(path))

    private val raf = RandomAccessFile(file, "r")
    override val size: Long = raf.length()

    @Synchronized
    override fun read(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
        if (offset >= size) return 0
        raf.seek(offset)
        val n = raf.read(dst, dstOff, minOf(len.toLong(), size - offset).toInt())
        return if (n < 0) 0 else n
    }

    override fun stamp(): String = "${file.length()}:${file.lastModified()}"

    override fun close() = raf.close()
}

/**
 * Fixed blocks of [inner] kept in memory, the most recently used first, so scrolling back and
 * forth over the same part of a file on a network drive reads it once.
 *
 * Decision: blocks of 64 KB, 64 of them (4 MB). Large enough that a screen of text is one or two
 * reads, small enough that the cache stays a rounding error beside the editor itself whatever the
 * file's size. The alternative, caching by the ranges asked for, keeps overlapping copies of the
 * same bytes and grows with the number of scroll stops rather than with what is on screen.
 */
class BlockCache(
    private val inner: ByteSource,
    private val blockSize: Int = 64 * 1024,
    private val blocks: Int = 64,
) : ByteSource {
    override val size: Long get() = inner.size

    private val cache = object : LinkedHashMap<Long, ByteArray>(blocks, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean = size > blocks
    }

    @Synchronized
    private fun block(index: Long): ByteArray {
        cache[index]?.let { return it }
        val start = index * blockSize
        val want = minOf(blockSize.toLong(), inner.size - start).toInt().coerceAtLeast(0)
        val buf = ByteArray(want)
        val got = inner.readFully(start, buf, 0, want)
        val b = if (got == want) buf else buf.copyOf(got)
        cache[index] = b
        return b
    }

    override fun read(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
        if (offset >= size || len <= 0) return 0
        val index = offset / blockSize
        val b = block(index)
        val at = (offset - index * blockSize).toInt()
        if (at >= b.size) return 0
        val n = minOf(len, b.size - at)
        System.arraycopy(b, at, dst, dstOff, n)
        return n
    }

    override fun stamp(): String = inner.stamp()

    /** Forgets every block: after a change on disk, nothing read before may be shown again. */
    @Synchronized
    fun drop() = cache.clear()

    override fun close() = inner.close()
}
