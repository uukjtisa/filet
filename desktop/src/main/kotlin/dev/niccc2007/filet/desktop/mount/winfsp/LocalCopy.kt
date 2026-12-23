package dev.niccc2007.filet.desktop.mount.winfsp

import java.io.File
import java.io.RandomAccessFile

/**
 * A file being edited in place, worked on here and sent whole when the program lets go of it.
 *
 * Only for what can't be streamed: a program that changes the middle of a file, or writes its header
 * last. A copy from Explorer never comes here.
 */
internal class LocalCopy(dir: File) : AutoCloseable {
    val file: File = File.createTempFile("edit-", ".part", dir.apply { mkdirs() })
    private val raf = RandomAccessFile(file, "rw")

    /** Whether it has changes the share doesn't have yet. */
    var dirty = false

    var size: Long
        @Synchronized get() = raf.length()
        @Synchronized set(v) { raf.setLength(v); dirty = true }

    @Synchronized
    fun write(offset: Long, b: ByteArray, len: Int = b.size) { raf.seek(offset); raf.write(b, 0, len); dirty = true }

    @Synchronized
    fun read(offset: Long, length: Int): ByteArray {
        // don't read past the end. been there
        val n = minOf(length.toLong(), raf.length() - offset).toInt()
        if (n <= 0) return ByteArray(0)
        return ByteArray(n).also { raf.seek(offset); raf.readFully(it) }
    }

    @Synchronized
    override fun close() { runCatching { raf.close() }; file.delete() }

    /** Closed, with the file left where it is. */
    @Synchronized
    fun keep(): File { runCatching { raf.close() }; return file }
}
