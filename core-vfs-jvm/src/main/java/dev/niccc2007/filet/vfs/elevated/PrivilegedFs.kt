package dev.niccc2007.filet.vfs.elevated

import java.io.InputStream
import java.io.OutputStream

/**
 * Files read and written by Elevated access's service rather than by Filet itself: the seam the
 * local provider uses for [ClosedFolders]. Plain paths in, plain answers out; every call blocks,
 * so callers are already on an IO thread. A failure throws [Refused].
 */
interface PrivilegedFs {
    /** Whether the service answered last time it was asked. Cheap: never touches the socket. */
    fun running(): Boolean

    /** The folder's entries, or null when [path] is not a folder. */
    fun list(path: String): List<Entry>?

    fun stat(path: String): Entry?

    fun openRead(path: String, offset: Long = 0): InputStream

    /** Bytes written go to the service as they are written; the file is complete when the stream is closed. */
    fun openWrite(path: String, append: Boolean): OutputStream

    fun mkdirs(path: String)

    fun delete(path: String, recursive: Boolean)

    fun rename(from: String, to: String)

    class Entry(val name: String, val isDir: Boolean, val size: Long, val mtime: Long)

    /** What the service said no with. */
    class Refused(val kind: Kind, message: String) : java.io.IOException(message) {
        enum class Kind { NOT_FOUND, DENIED, EXISTS, NOT_EMPTY, IO, GONE }
    }
}
