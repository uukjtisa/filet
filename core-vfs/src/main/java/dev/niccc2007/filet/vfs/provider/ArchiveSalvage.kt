package dev.niccc2007.filet.vfs.provider

import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import java.util.Collections
import java.util.LinkedHashMap

/**
 * Reading an archive that is a little broken, the way 7-Zip and WinRAR read one, instead of
 * showing an empty folder.
 *
 * Three kinds of damage cover nearly every archive that "opens in WinRAR but not here":
 *
 * 1. **Something written in front of it.** A download page's error text, a mail gateway's
 *    banner, a self-extractor stub. Every format's reader here looked for its signature at
 *    byte 0 only. [ArchiveStart] finds where the archive really begins, and each reader starts
 *    there. Found on a RAR that arrived with 649 bytes of a website's PHP warnings in front.
 * 2. **Cut short.** A download that stopped, a card pulled out mid-copy. Everything before the
 *    cut is intact; the readers now list it and say where reading stopped, rather than throwing
 *    the whole listing away at the first error.
 * 3. **A damaged table of contents.** A zip's central directory sits at the very end, so a cut
 *    short zip loses it first. The zip reader then reads the files from their own headers, as
 *    Info-ZIP's `zip -FF` does; a 7z whose header was never written is read with
 *    commons-compress's recovery.
 *
 * What is NOT done: rebuilding damaged compressed data. That needs recovery records (a RAR
 * feature only RARLAB's own tools implement) or parity files, and neither is in the file being
 * read. A file broken inside is extracted as far as it goes, the part that could be read is
 * kept, and the job names it.
 */
object ArchiveStart {

    /**
     * How far in to look. 7-Zip looks through a few megabytes for a self-extractor's payload;
     * junk in front of an archive downloaded from a web page is a few kilobytes of text, so one
     * MiB finds every case seen without reading much of a big archive that has no junk at all.
     */
    const val WINDOW = 1 shl 20

    /**
     * Where the archive of [kind] starts in [head], or null when it does not appear in it.
     *
     * [formatId] separates the tar family: a `tar.gz` starts with gzip's signature, a plain tar
     * with nothing at all at byte 0 (its mark, `ustar`, is at 257 inside the first header).
     */
    fun find(head: ByteArray, kind: ArchiveKind, formatId: String): Int? {
        val signatures = signaturesOf(kind, formatId)
        val tarMark = kind == ArchiveKind.TAR && formatId == "tar"
        for (i in head.indices) {
            for (sig in signatures) if (matches(head, i, sig)) return i
            if (tarMark && matches(head, i + TAR_MARK_AT, USTAR)) return i
        }
        // A plain tar whose first header is not `ustar` (old v7 tar) has no mark to find; byte
        // 0 is the only honest answer, and the reader says whether it is one.
        return if (tarMark || signatures.isEmpty()) 0 else null
    }

    /**
     * Where the archive starts in [file], read from its first [WINDOW] bytes. Remembered per
     * version of the file, because every member opened asks again.
     */
    fun of(file: File, kind: ArchiveKind, formatId: String): Long? {
        val key = "${file.absolutePath}|${file.length()}|${file.lastModified()}|$formatId"
        known[key]?.let { return it.takeIf { v -> v >= 0 } }
        // The common case first: the signature at byte 0, from a read of half a kilobyte. Only
        // a file without it pays for reading the whole window.
        val first = FileInputStream(file).use { readUpTo(it, FIRST_LOOK) }
        val at = if (find(first, kind, formatId) == 0) 0L
        else find(FileInputStream(file).use { readUpTo(it, WINDOW) }, kind, formatId)?.toLong()
        known[key] = at ?: -1L
        return at
    }

    private fun readUpTo(input: InputStream, max: Int): ByteArray {
        val buf = ByteArray(max)
        var read = 0
        while (read < max) {
            val n = input.read(buf, read, max - read)
            if (n <= 0) break
            read += n
        }
        return buf.copyOf(read)
    }

    private fun signaturesOf(kind: ArchiveKind, formatId: String): List<ByteArray> = when (kind) {
        ArchiveKind.ZIP -> listOf(bytes(0x50, 0x4B, 0x03, 0x04), bytes(0x50, 0x4B, 0x05, 0x06))
        ArchiveKind.RAR -> listOf(bytes(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07))
        ArchiveKind.SEVEN_ZIP -> listOf(bytes(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C))
        ArchiveKind.TAR, ArchiveKind.STREAM -> when (formatId.substringAfterLast('.')) {
            "gz", "tgz" -> listOf(bytes(0x1F, 0x8B, 0x08))
            "bz2", "tbz2" -> listOf(bytes(0x42, 0x5A, 0x68))
            "xz", "txz" -> listOf(bytes(0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00))
            else -> emptyList()
        }
    }

    private fun matches(head: ByteArray, at: Int, sig: ByteArray): Boolean {
        if (at < 0 || at + sig.size > head.size) return false
        // does it at least look like a zip
        for (j in sig.indices) if (head[at + j] != sig[j]) return false
        return true
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private val USTAR = "ustar".toByteArray(Charsets.US_ASCII)
    // tar hides its name 257 bytes in. why
    private const val TAR_MARK_AT = 257
    private const val FIRST_LOOK = 512

    private val known: MutableMap<String, Long> =
        Collections.synchronizedMap(object : LinkedHashMap<String, Long>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>) = size > 32
        })
}

/**
 * An archive that cannot be read, or a member that could only be read in part, said in words a
 * person can act on. Its message is shown as it is, where a raw library exception would have
 * named a compression method by number or said nothing at all.
 */
class ArchiveUnreadable(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * What was wrong with an archive that was read anyway, for the note above its listing.
 *
 * @param junk bytes of something else before the archive began.
 * @param rebuilt the table of contents was damaged and the files were found another way.
 * @param stopped reading ended before the archive did; the library's reason.
 * @param cutShort members whose data does not reach its end.
 */
data class ArchiveDamage(
    val junk: Long = 0L,
    val rebuilt: Boolean = false,
    val stopped: String? = null,
    val cutShort: List<String> = emptyList(),
) {
    val any: Boolean get() = junk > 0 || rebuilt || stopped != null || cutShort.isNotEmpty()
    private val broken: Boolean get() = rebuilt || stopped != null || cutShort.isNotEmpty()

    /** The note, in two or three short sentences, or null when nothing was wrong. */
    fun sentence(): String? {
        if (!any) return null
        val parts = ArrayList<String>()
        if (broken) parts += "This archive is damaged."
        if (junk > 0) parts += "Other data was written in front of it (${sizeOf(junk)}); Filet read past it."
        if (rebuilt) parts += "Its table of contents is broken, so the files were found one by one."
        if (stopped != null) parts += "It ends early: only the files before that point are listed."
        if (cutShort.isNotEmpty()) {
            val names = cutShort.map { it.substringAfterLast('/') }
            val shown = if (names.size <= 2) names.joinToString(" and ") else "${names[0]}, ${names[1]} and ${names.size - 2} more"
            parts += "Incomplete: $shown. Extracting keeps what could be read."
        }
        return parts.joinToString(" ")
    }

    companion object {
        private val seen: MutableMap<String, ArchiveDamage> =
            Collections.synchronizedMap(object : LinkedHashMap<String, ArchiveDamage>(16, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArchiveDamage>) = size > 32
            })

        private fun key(file: File) = "${file.absolutePath}|${file.length()}|${file.lastModified()}"

        /** Remember what [file] was found like, for this version of it. Nothing is kept for a whole one. */
        fun record(file: File, damage: ArchiveDamage) {
            if (damage.any) seen[key(file)] = damage else seen.remove(key(file))
        }

        /** What [file] was found like when it was last read, or null when it was whole or not read yet. */
        fun of(file: File): ArchiveDamage? = seen[key(file)]

        private fun sizeOf(bytes: Long): String = when {
            bytes < 1024 -> "$bytes bytes"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> "${bytes / (1024 * 1024)} MB"
        }
    }
}

/** [file] read from [base] on, for a stream reader whose archive starts past junk. */
internal fun inputFrom(file: File, base: Long): InputStream {
    val input = FileInputStream(file)
    try {
        var left = base
        while (left > 0) {
            val n = input.skip(left)
            if (n <= 0) throw IOException("${file.name} is shorter than expected.")
            left -= n
        }
        return input
    } catch (e: IOException) {
        input.close()
        throw e
    }
}

/**
 * [file] as a channel whose position 0 is byte [base] of the file, for a reader that seeks (7z)
 * and whose archive starts past junk. Read-only.
 */
internal class OffsetChannel(file: File, private val base: Long) : SeekableByteChannel {
    private val raf = RandomAccessFile(file, "r")
    private val channel: FileChannel = raf.channel

    init { channel.position(base) }

    override fun read(dst: ByteBuffer): Int = channel.read(dst)
    override fun write(src: ByteBuffer): Int = throw NonWritableChannelException()
    override fun position(): Long = channel.position() - base
    override fun position(newPosition: Long): SeekableByteChannel = apply { channel.position(base + newPosition) }
    override fun size(): Long = channel.size() - base
    override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
    override fun isOpen(): Boolean = channel.isOpen
    override fun close() { channel.close(); raf.close() }
}

/**
 * A member's bytes with any read failure said as damage to that member.
 *
 * A library's own exception for a cut-short member reads "Truncated TAR archive" or
 * "Unexpected end of ZLIB input stream", or names a CRC. What a person needs is which file and
 * what happened to it; the bytes already read have been passed on, and extraction keeps them.
 */
internal class DamageAware(
    input: InputStream,
    private val leaf: String,
    /** The sentence for a failed read when it is known better than as damage: a missing part. */
    private val why: String? = null,
) : FilterInputStream(input) {
    override fun read(): Int = guard { super.read() }
    override fun read(b: ByteArray, off: Int, len: Int): Int = guard { super.read(b, off, len) }
    override fun skip(n: Long): Long = guard { super.skip(n) }

    private inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: ArchiveUnreadable) {
        throw e
    } catch (e: IOException) {
        throw ArchiveUnreadable(why ?: cutShortMessage(leaf), e)
    }

    companion object {
        fun cutShortMessage(leaf: String): String =
            "$leaf is damaged in the archive; the part before the damage was kept."
    }
}

/**
 * [input], then an [ArchiveUnreadable] where its end would be: for a member whose bytes were
 * recovered only in part, so a copy keeps them and still fails, naming the file.
 */
internal class CutShort(input: InputStream, private val leaf: String) : FilterInputStream(input) {
    override fun read(): Int = super.read().also { if (it < 0) fail() }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it < 0) fail() }
    private fun fail(): Nothing = throw ArchiveUnreadable(DamageAware.cutShortMessage(leaf))
}
