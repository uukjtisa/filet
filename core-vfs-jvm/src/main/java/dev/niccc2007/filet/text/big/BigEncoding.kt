package dev.niccc2007.filet.text.big

import dev.niccc2007.filet.text.TextCodec
import java.nio.charset.Charset

/**
 * How a big file's bytes are text: [TextCodec]'s answer, read from the first bytes alone, and
 * what reading a part of the file needs from it.
 *
 * A window of a big file starts and ends wherever the screen is, so it can start inside a
 * character. UTF-8 says where one starts (never on a byte of the form 10xxxxxx); UTF-16 starts on
 * an even byte, and not on the second half of a surrogate pair. Decoding from a byte that is not a
 * start gives a replacement character, which a save would then write over the real one.
 *
 * Offsets here are the document's: bytes after the byte order mark, which [bomBytes] holds and a
 * save writes back first.
 */
class BigEncoding(val charset: String, val bom: Boolean) {

    val unit: Int = if (charset.startsWith("UTF-16")) 2 else 1
    private val bigEndian = charset == "UTF-16BE"
    private val cs: Charset = Charset.forName(charset)

    val bomBytes: ByteArray = when {
        !bom -> ByteArray(0)
        charset == "UTF-16LE" -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        charset == "UTF-16BE" -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        else -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }

    fun decode(b: ByteArray, off: Int, len: Int): String = String(b, off, len, cs)

    fun encode(s: String): ByteArray = s.toByteArray(cs)

    /**
     * Newlines among [buf]'s bytes from [from] to [to], where [buf] index [from] is document offset
     * [abs]. UTF-16 counts only code units on an even document offset.
     */
    fun countNewlines(buf: ByteArray, from: Int, to: Int, abs: Long): Long {
        var n = 0L
        if (unit == 1) {
            for (i in from until to) if (buf[i] == NL) n++
            return n
        }
        var i = from + ((abs and 1L).toInt())
        // jump two bytes. utf-16 life
        while (i + 1 < to) {
            if (isNl16(buf, i)) n++
            i += 2
        }
        return n
    }

    /** The index in [buf] (from [from] to [to], [abs] as above) just after the [k]th newline, or -1. */
    fun afterNewline(buf: ByteArray, from: Int, to: Int, abs: Long, k: Long): Int {
        var seen = 0L
        if (unit == 1) {
            for (i in from until to) if (buf[i] == NL && ++seen == k) return i + 1
            return -1
        }
        var i = from + ((abs and 1L).toInt())
        while (i + 1 < to) {
            if (isNl16(buf, i) && ++seen == k) return i + 2
            i += 2
        }
        return -1
    }

    /** The index in [buf] of the last newline's end before [to], or -1. */
    fun lastLineStart(buf: ByteArray, from: Int, to: Int, abs: Long): Int {
        if (unit == 1) {
            for (i in to - 1 downTo from) if (buf[i] == NL) return i + 1
            return -1
        }
        var i = to - 2
        if (((abs + (i - from)) and 1L) != 0L) i--
        while (i >= from) {
            if (isNl16(buf, i)) return i + 2
            i -= 2
        }
        return -1
    }

    private fun isNl16(b: ByteArray, i: Int): Boolean =
        if (bigEndian) b[i].toInt() == 0 && b[i + 1] == NL else b[i] == NL && b[i + 1].toInt() == 0

    /**
     * Moves [i] (an index into [buf], [buf] index 0 being document offset [abs0]) back to the start
     * of the character it is in, never past [floor].
     */
    fun charStart(buf: ByteArray, i: Int, abs0: Long, floor: Int = 0): Int {
        var k = i
        if (unit == 1) {
            var back = 0
            while (k > floor && back < 3 && k < buf.size && (buf[k].toInt() and 0xC0) == 0x80) {
                k--
                back++
            }
            return k
        }
        if (((abs0 + k) and 1L) != 0L) k--
        // The second half of a surrogate pair is not a start: step back over it.
        if (k - 2 >= floor && k + 1 < buf.size) {
            val u = if (bigEndian) ((buf[k].toInt() and 0xFF) shl 8) or (buf[k + 1].toInt() and 0xFF)
            else ((buf[k + 1].toInt() and 0xFF) shl 8) or (buf[k].toInt() and 0xFF)
            if (u in 0xDC00..0xDFFF) k -= 2
        }
        return maxOf(k, floor)
    }

    /**
     * Moves [i] forward to the first character start at or after it ([buf] index 0 being document
     * offset [abs0]): past a UTF-8 character's trailing bytes, or onto an even UTF-16 unit that is
     * not the second half of a pair.
     */
    fun charStartForward(buf: ByteArray, i: Int, abs0: Long, limit: Int = buf.size): Int {
        var k = i
        if (unit == 1) {
            var steps = 0
            while (k < limit && steps < 3 && (buf[k].toInt() and 0xC0) == 0x80) {
                k++
                steps++
            }
            return k
        }
        if (((abs0 + k) and 1L) != 0L) k++
        if (k + 1 < limit && unitAt16(buf, k) in 0xDC00..0xDFFF) k += 2
        return minOf(k, limit)
    }

    /** How many of the first [n] bytes of [buf] (index 0 at document offset [abs0]) are whole characters. */
    fun wholeEnd(buf: ByteArray, n: Int, abs0: Long): Int {
        if (unit == 1) return TextCodec.wholeUtf8(buf, n)
        var k = n
        if (((abs0 + k) and 1L) != 0L) k--
        if (k >= 2 && unitAt16(buf, k - 2) in 0xD800..0xDBFF) k -= 2
        return k
    }

    /** The bytes code point [cp] takes in this encoding. */
    fun bytesOf(cp: Int): Int = if (unit == 2) (if (cp > 0xFFFF) 4 else 2) else when {
        cp < 0x80 -> 1
        cp < 0x800 -> 2
        cp < 0x10000 -> 3
        else -> 4
    }

    /** The UTF-16 code unit at byte [i] of [b]. */
    fun unitAt16(b: ByteArray, i: Int): Int =
        if (bigEndian) ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
        else ((b[i + 1].toInt() and 0xFF) shl 8) or (b[i].toInt() and 0xFF)

    companion object {
        private const val NL: Byte = 0x0A

        /** The encoding of a file that starts with [head] (its first few KB). */
        fun of(head: ByteArray): BigEncoding {
            val e = TextCodec.decode(head).encoding
            return BigEncoding(e.charset, e.bom)
        }
    }
}
