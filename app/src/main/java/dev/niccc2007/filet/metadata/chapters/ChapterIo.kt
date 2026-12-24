package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.playback.parts.Chapter

/** Thrown when a file asks for more reading than any honest one needs. Caught at the entry points. */
internal class Over : RuntimeException("over budget") {
    // Thrown in loops a hostile file can drive; a stack trace per throw is wasted work.
    override fun fillInStackTrace(): Throwable = this
}

internal object Limits {
    /** More chapters than this is a file made to burn time, not a film. */
    const val MAX_CHAPTERS = 5000
    const val MAX_NAME = 500
}

/**
 * The only door to a file. A hostile file claims sizes of its own, so nothing is allocated from a claim
 * before it is checked against the real size, and a file that needs more reads or bytes than [maxReads] and
 * [maxBytes] allow is given up on ([Over]) instead of being followed.
 */
internal class Guard(
    private val src: ChapterBytes,
    private val maxReads: Int = 60_000,
    private val maxBytes: Long = 96L shl 20,
    private val maxChunk: Int = 16 shl 20,
) : ChapterBytes {
    override val size: Long = maxOf(0L, src.size)
    private var reads = 0
    private var total = 0L

    override fun read(at: Long, into: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0 || at < 0 || at >= size || offset < 0 || offset >= into.size) return 0
        if (++reads > maxReads) throw Over()
        val n = minOf(length.toLong(), size - at, (into.size - offset).toLong()).toInt()
        total += n
        if (total > maxBytes) throw Over()
        return src.read(at, into, offset, n).coerceIn(0, n)
    }

    override fun bytes(at: Long, length: Int): ByteArray? {
        if (length < 0 || at < 0 || length.toLong() > size - at) return null
        if (length > maxChunk) throw Over()
        val out = ByteArray(length)
        var n = 0
        while (n < length) {
            val r = read(at + n, out, n, length - n)
            if (r <= 0) return null
            n += r
        }
        return out
    }

    /** Up to [length] bytes, fewer at the end of the file; null when nothing is there. */
    fun upTo(at: Long, length: Int): ByteArray? {
        if (at < 0 || at >= size) return null
        return bytes(at, minOf(length.toLong(), size - at).toInt())
    }
}

internal class ArrayBytes(private val a: ByteArray) : ChapterBytes {
    override val size: Long get() = a.size.toLong()

    override fun read(at: Long, into: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0 || at < 0 || at >= a.size || offset < 0 || offset >= into.size) return 0
        val n = minOf(length.toLong(), a.size - at, (into.size - offset).toLong()).toInt()
        System.arraycopy(a, at.toInt(), into, offset, n)
        return n
    }
}

/** [length] bytes of [src] from [from], read as if they were a file of their own. */
internal class Slice(private val src: ChapterBytes, private val from: Long, length: Long) : ChapterBytes {
    override val size: Long = maxOf(0L, minOf(length, src.size - from))

    override fun read(at: Long, into: ByteArray, offset: Int, length: Int): Int {
        if (at < 0 || at >= size || length <= 0) return 0
        return src.read(from + at, into, offset, minOf(length.toLong(), size - at).toInt())
    }

    override fun bytes(at: Long, length: Int): ByteArray? {
        if (length < 0 || at < 0 || length.toLong() > size - at) return null
        return src.bytes(from + at, length)
    }
}

internal fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
internal fun ByteArray.u16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
internal fun ByteArray.u32(i: Int): Long =
    (u8(i).toLong() shl 24) or (u8(i + 1).toLong() shl 16) or (u8(i + 2).toLong() shl 8) or u8(i + 3).toLong()

internal fun ByteArray.i32(i: Int): Int = u32(i).toInt()
internal fun ByteArray.u64(i: Int): Long = (u32(i) shl 32) or u32(i + 4)
internal fun ByteArray.u32le(i: Int): Long =
    u8(i).toLong() or (u8(i + 1).toLong() shl 8) or (u8(i + 2).toLong() shl 16) or (u8(i + 3).toLong() shl 24)

internal fun fourcc(s: String): Int =
    (s[0].code shl 24) or (s[1].code shl 16) or (s[2].code shl 8) or s[3].code

internal fun u32Bytes(v: Long): ByteArray =
    byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

internal fun u64Bytes(v: Long): ByteArray = u32Bytes(v ushr 32) + u32Bytes(v and 0xFFFFFFFFL)

/** What a person sees as a chapter's name: no control characters, trimmed, never longer than [Limits.MAX_NAME]. */
internal fun cleanName(s: String): String {
    val sb = StringBuilder(minOf(s.length, Limits.MAX_NAME + 8))
    for (c in s) {
        if (sb.length > Limits.MAX_NAME + 8) break
        if (c >= ' ' && c != '\u007F') sb.append(c) else if (c == '\t' || c == '\n' || c == '\r') sb.append(' ')
    }
    var t = sb.toString().trim()
    if (t.length > Limits.MAX_NAME) {
        t = t.substring(0, Limits.MAX_NAME)
        if (t.last().isHighSurrogate()) t = t.dropLast(1)
    }
    return t
}

/** Time order, none before the start, and no more than [Limits.MAX_CHAPTERS]. */
internal fun tidy(list: List<Chapter>): List<Chapter> =
    list.filter { it.at >= 0 }.sortedBy { it.at }.take(Limits.MAX_CHAPTERS)
