package dev.niccc2007.filet.vfs.provider

import java.io.FileDescriptor
import java.io.FileOutputStream

/**
 * The Kotlin side of the RAR reader.
 *
 * Four calls, no state, no handles crossing the boundary. Everything that could be decided in
 * Kotlin is decided in Kotlin, because every line of C in a file manager with access to the
 * whole device is a line that can corrupt its heap.
 *
 * ## Why there is native code here at all
 *
 * Every RAR decoder published for the JVM - `junrar`, `sevenzipjbinding` - descends from
 * RARLAB's UnRAR source. That licence forbids using the sources to build a RAR-compatible
 * archiver, which is a field-of-use restriction, and GPL-3 section 7 does not allow one to be
 * added to a GPL-3 work. Linking one into Filet would be a licence violation, not an oversight,
 * so RAR was refused outright until this module.
 *
 * libarchive's two RAR readers are not derived from that source: the RAR4 reader is Tim
 * Kientzle's and Andres Mejia's, the RAR5 reader is Grzegorz Antoniak's own implementation, and
 * both are BSD-2-Clause. GPL-3 can take BSD. That is the entire reason the answer changed.
 *
 * ## What it still will not do
 *
 * **Create a RAR.** Reading a format is not the same as writing one, and writing RAR is
 * precisely what RARLAB's licence protects. Filet creates zip, tar, tar.gz, tar.bz2, tar.xz and
 * 7z; it reads RAR and says so.
 */
object RarNative {

    /** Whether the library loaded. False on a build without the native module, never a crash. */
    val available: Boolean = runCatching { System.loadLibrary("filetrar") }.isSuccess

    /** One entry as libarchive described it. */
    data class Entry(
        val path: String,
        val isDirectory: Boolean,
        val size: Long,
        /** Seconds since the epoch, as RAR stores it. */
        val modifiedAt: Long,
        /** Its data does not reach its end: the archive is cut short or broken inside it. */
        val damaged: Boolean = false,
    )

    /**
     * What a listing found.
     *
     * @param stopped why reading ended early, in libarchive's words, or null when it reached
     *   the end. With [entries] empty it means the file could not be read as a RAR at all,
     *   which is a different answer from an empty archive and must not be shown as one.
     */
    data class Listing(val entries: List<Entry>, val stopped: String?)

    /**
     * Everything in [osPath] that could be read, and why reading stopped if it stopped early.
     *
     * @param base where the archive starts in the file: 0, or past junk written in front of it
     *   (see `ArchiveStart`).
     * @param passphrase for an encrypted archive. Null is the normal case.
     */
    fun list(osPath: String, base: Long = 0L, passphrase: String? = null): Listing {
        if (!available) return Listing(emptyList(), "the RAR reader is not in this build")
        // c code. hold onto something
        val lines = runCatching { nativeList(osPath, passphrase, base) }.getOrElse {
            return Listing(emptyList(), it.message ?: "unreadable")
        } ?: return Listing(emptyList(), "unreadable")
        return listingOf(lines.asList())
    }

    /** The wire lines as a [Listing]: entries, then at most one `!` line saying why it stopped. */
    fun listingOf(lines: List<String>): Listing {
        var stopped: String? = null
        val entries = ArrayList<Entry>(lines.size)
        for (line in lines) {
            if (line.startsWith("!\t")) stopped = line.split('\t', limit = 5).getOrNull(4) ?: "unreadable"
            else parse(line)?.let { entries += it }
        }
        return Listing(entries, stopped)
    }

    /**
     * Write one entry into [into].
     *
     * @return bytes written; -1 if the entry was not found or the archive could not be opened;
     *   or, for an entry whose data breaks part way, `-2 - written`, see [cutShortAt].
     *
     * The destination is a stream the CALLER opened, never a path handed to C. That is R3 as it
     * applies to native code: a function that takes a destination path is one that can be
     * talked into writing outside the folder the user picked, which is the classic archive
     * traversal bug and the classic way an archive tool becomes an exploit.
     */
    fun extract(osPath: String, entry: String, into: FileOutputStream, base: Long = 0L, passphrase: String? = null): Long {
        if (!available) return -1
        // let c write the file. what's the worst that can happen
        return runCatching { nativeExtract(osPath, entry, fdOf(into.fd), passphrase, base) }.getOrDefault(-1)
    }

    /**
     * Every file in [osPath], in order and in one pass, down [into], one end of a socket pair. What
     * is sent is described in `rar_bridge.c` and read by `RarFrames`.
     *
     * Returns when all of it has been sent, or soon after the other end was closed. A socket and
     * nothing else: the native side writes in a way only sockets have, so that nobody reading is an
     * error and not a signal.
     */
    fun stream(osPath: String, into: FileDescriptor, base: Long = 0L) {
        if (available) nativeStream(osPath, fdOf(into), base)
    }

    /** For an [extract] result: the bytes that came out before the damage, or null when it did not break. */
    fun cutShortAt(result: Long): Long? = if (result <= -2L) -2L - result else null

    /** Whether this file really is a RAR, by reading its first header rather than its name. */
    fun canRead(osPath: String): Boolean =
        available && runCatching { nativeCanRead(osPath) }.getOrDefault(false)

    // ── wire ──

    /**
     * `isDir \t size \t mtime \t flags \t name`, with the name last. Flags is `d` for an entry
     * whose data does not reach its end.
     *
     * The name is last because it is the only field that can contain a tab, so the split is
     * bounded at three and a filename with a tab in it cannot shift the other columns. An
     * archive is untrusted input and its filenames are the most attacker-controlled part of it.
     */
    internal fun parse(line: String): Entry? {
        val parts = line.split('\t', limit = 5)
        if (parts.size < 5 || parts[0] == "!") return null
        val name = parts[4]
        if (name.isEmpty()) return null
        return Entry(
            path = name,
            isDirectory = parts[0] == "1",
            size = parts[1].toLongOrNull() ?: 0L,
            modifiedAt = parts[2].toLongOrNull() ?: 0L,
            damaged = parts[3] == "d",
        )
    }

    private fun fdOf(fd: FileDescriptor): Int {
        // FileDescriptor.getInt$ is hidden but stable, and the alternative is another JNI call
        // to convert one. Reflective, so a future platform change degrades to "cannot extract"
        // rather than to a crash.
        val field = FileDescriptor::class.java.getDeclaredField("descriptor")
        field.isAccessible = true
        return field.getInt(fd)
    }

    @JvmStatic private external fun nativeList(path: String, passphrase: String?, base: Long): Array<String>?
    @JvmStatic private external fun nativeExtract(path: String, entry: String, fd: Int, passphrase: String?, base: Long): Long
    @JvmStatic private external fun nativeStream(path: String, fd: Int, base: Long)
    @JvmStatic private external fun nativeCanRead(path: String): Boolean
}
