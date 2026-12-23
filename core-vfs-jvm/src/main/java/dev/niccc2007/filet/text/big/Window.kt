package dev.niccc2007.filet.text.big

import dev.niccc2007.filet.text.Clusters

/**
 * The part of a big document the editor is showing, as the text the editor is given, and the
 * map back from that text to the document's bytes.
 *
 * The editor (sora) is given a few hundred kilobytes around what is on screen, never the file.
 * Its text differs from the document's in two ways:
 *
 *  - **Virtual breaks.** A line longer than [WRAP] characters is given to the editor as rows of
 *    at most that length, with a newline between them that is not in the file. sora lays a line
 *    out as one run, and a minified JSON of seventeen megabytes on one line would never be laid
 *    out at all. The breaks sit only at a character boundary ([Clusters.start]), never inside a
 *    conjunct or an emoji, never straight after a carriage return, and are never saved.
 *  - **Where it starts.** A window starts at the start of a line when there is one close behind
 *    the point asked for, and otherwise at a character start inside a long line ([midLine]).
 *
 * Every character keeps the number of file bytes it stands for ([lens]): a virtual break stands
 * for none, and a byte that is not valid UTF-8 is shown as U+FFFD but still stands for its one
 * byte. Offsets are therefore read from the file's own bytes, never from re-encoding what is
 * shown. Bug avoided here: re-encoding made a single invalid byte count as the three bytes of a
 * replacement character, which put every edit after it in the wrong place and wrote the
 * replacement character over the original byte on save.
 *
 * Every edit the editor reports goes through [apply], which keeps this mirror of the editor's
 * text in step and turns the edit into a change of document bytes. sora keeps each line's own
 * ending (LF, CR or CRLF) and counts it at its real length, so its positions and this text agree
 * character for character.
 */
class Window private constructor(
    val start: Long,
    private val enc: BigEncoding,
    private val text: StringBuilder,
    private var lens: ByteArray,
    private var wraps: IntArray,
    /** Whether [start] is inside a line, not at its start. */
    val midLine: Boolean,
) {
    /** A change to the document: [length] bytes at [at] replaced by [bytes]. */
    class Edit(val at: Long, val length: Long, val bytes: ByteArray)

    /** The text to give the editor. */
    fun text(): String = text.toString()

    /** How many characters the editor holds. */
    val chars: Int get() = text.length

    /** Where the window ends in the document. */
    val end: Long get() = start + sum(0, text.length)

    /** The editor's text positions that are a virtual break, in order. */
    fun wraps(): IntArray = wraps.copyOf()

    /** Whether the editor's character at [i] is a break this window added. */
    fun isWrap(i: Int): Boolean = wraps.binarySearch(i) >= 0

    private fun sum(from: Int, to: Int): Long {
        var s = 0L
        for (k in from until to) s += lens[k]
        return s
    }

    /** The document offset of the editor's position [i] (0..text length). */
    fun offsetOf(i: Int): Long = start + sum(0, i.coerceIn(0, text.length))

    /** The editor's position of document offset [at], or null when outside this window. */
    fun indexOf(at: Long): Int? {
        if (at < start) return null
        var bytes = start
        var i = 0
        // bytes and letters are never the same number
        while (i < text.length && bytes < at) {
            bytes += lens[i]
            i++
        }
        if (bytes < at) return null
        // Never between the halves of a pair: the second half stands for no bytes of its own.
        while (i < text.length && lens[i].toInt() == 0 && Character.isLowSurrogate(text[i])) i++
        return i
    }

    /** The editor's text from [from] to [to] without the virtual breaks: what a copy carries. */
    fun realText(from: Int, to: Int): String {
        val sb = StringBuilder(to - from)
        for (k in from until to) if (!isWrap(k)) sb.append(text[k])
        return sb.toString()
    }

    /**
     * The editor replaced its text from [from] to [to] with [inserted]: keeps the mirror in step
     * and returns the document change, or null when only virtual breaks were touched.
     */
    fun apply(from: Int, to: Int, inserted: String): Edit? {
        val atByte = offsetOf(from)
        val removedBytes = sum(from, to)
        val insertBytes = enc.encode(inserted)
        val newLens = lensOf(inserted)
        text.replace(from, to, inserted)
        val grown = ByteArray(lens.size - (to - from) + newLens.size)
        System.arraycopy(lens, 0, grown, 0, from)
        System.arraycopy(newLens, 0, grown, from, newLens.size)
        System.arraycopy(lens, to, grown, from + newLens.size, lens.size - to)
        lens = grown
        // Breaks inside the replaced span are gone; those after it move by the change in length.
        val delta = inserted.length - (to - from)
        val kept = ArrayList<Int>(wraps.size)
        for (b in wraps) {
            when {
                b < from -> kept += b
                b >= to -> kept += b + delta
            }
        }
        wraps = kept.toIntArray()
        if (removedBytes == 0L && insertBytes.isEmpty()) return null
        return Edit(atByte, removedBytes, insertBytes)
    }

    /** The bytes each character of typed [s] stands for: a pair's first half carries them all. */
    private fun lensOf(s: String): ByteArray {
        val out = ByteArray(s.length)
        var i = 0
        while (i < s.length) {
            val cp = Character.codePointAt(s, i)
            val n = Character.charCount(cp)
            if (enc.unit == 2) {
                for (k in 0 until n) out[i + k] = 2
            } else {
                out[i] = enc.bytesOf(cp).toByte()
            }
            i += n
        }
        return out
    }

    companion object {
        /** Rows of a long line are at most this many characters. */
        const val WRAP = 1_000

        /** How far back from the point asked for a line's start is looked for. */
        const val BACK = 16 * 1024

        /**
         * The window around document offset [at], about [size] bytes of [doc] (fewer at the end):
         * from the start of [at]'s line when it is within [BACK] bytes, else from a character
         * start at most [BACK] before [at]; ending at a line's end when one is in the second half,
         * else at the last whole character.
         */
        fun around(doc: Pieces, enc: BigEncoding, at: Long, size: Int = 256 * 1024): Window {
            val len = doc.length
            val target = at.coerceIn(0, len)
            val backFrom = maxOf(0L, target - BACK)
            val head = ByteArray((target - backFrom).toInt())
            val got = doc.read(backFrom, head, 0, head.size)
            val ls = enc.lastLineStart(head, 0, got, backFrom)
            val start: Long
            val mid: Boolean
            when {
                ls >= 0 -> { start = backFrom + ls; mid = false }
                backFrom == 0L -> { start = 0; mid = false }
                else -> { start = backFrom + enc.charStartForward(head, 0, backFrom, got); mid = true }
            }
            val want = minOf(size.toLong(), len - start).toInt()
            val buf = ByteArray(want)
            val n = doc.read(start, buf, 0, want)
            var cut = n
            if (start + n < len) {
                val lastEnd = enc.lastLineStart(buf, 0, n, start)
                cut = if (lastEnd >= n / 2) lastEnd else enc.wholeEnd(buf, n, start)
            }
            return of(start, enc, buf, cut, mid)
        }

        /** A window over the first [n] bytes of [bytes] (document offset [start]), long lines wrapped. */
        fun of(start: Long, enc: BigEncoding, bytes: ByteArray, n: Int, midLine: Boolean): Window {
            val chars = StringBuilder(n + n / WRAP + 8)
            var lens = ByteArray(n + n / WRAP + 8)
            val wraps = ArrayList<Int>()
            fun put(c: Char, l: Int) {
                if (chars.length == lens.size) lens = lens.copyOf(lens.size * 2)
                lens[chars.length] = l.toByte()
                chars.append(c)
            }
            var lineStart = 0 // in chars
            var i = 0
            while (i < n) {
                val before = chars.length
                i = decodeOne(enc, bytes, i, n, ::put)
                // A line grows past WRAP: break it at the last character start before the limit.
                if (chars.length - lineStart > WRAP && chars[before] != '\n') {
                    val line = chars.subSequence(lineStart, chars.length)
                    var cut = lineStart + Clusters.start(line, WRAP, 1)
                    if (cut <= lineStart) cut = lineStart + WRAP
                    if (chars[cut - 1] == '\r') cut++
                    if (cut < chars.length) {
                        insertBreak(chars, cut, { lens }, { lens = it })
                        wraps += cut
                        lineStart = cut + 1
                    }
                }
                if (chars.isNotEmpty() && chars[chars.length - 1] == '\n' && chars.length - 1 >= before) {
                    lineStart = chars.length
                }
            }
            return Window(start, enc, chars, lens.copyOf(chars.length), wraps.toIntArray(), midLine)
        }

        /** Puts a virtual break into [chars] at [at], with a zero byte count, shifting what follows. */
        private fun insertBreak(chars: StringBuilder, at: Int, get: () -> ByteArray, set: (ByteArray) -> Unit) {
            var l = get()
            if (chars.length + 1 > l.size) l = l.copyOf(l.size * 2)
            System.arraycopy(l, at, l, at + 1, chars.length - at)
            l[at] = 0
            set(l)
            chars.insert(at, '\n')
        }

        /**
         * Decodes the character at [i] of [b] (up to [n]) through [put], returning the index after
         * it. UTF-8 that is not valid (a stray continuation byte, an overlong form, a surrogate, a
         * sequence cut short) is one U+FFFD per byte, standing for that byte.
         */
        private fun decodeOne(enc: BigEncoding, b: ByteArray, i: Int, n: Int, put: (Char, Int) -> Unit): Int {
            if (enc.unit == 2) {
                if (i + 1 >= n) { put('�', n - i); return n }
                val u = enc.unitAt16(b, i)
                put(u.toChar(), 2)
                return i + 2
            }
            val x = b[i].toInt() and 0xFF
            if (x < 0x80) { put(x.toChar(), 1); return i + 1 }
            val need = when (x) {
                in 0xC2..0xDF -> 2
                in 0xE0..0xEF -> 3
                in 0xF0..0xF4 -> 4
                else -> 0
            }
            if (need == 0 || i + need > n) { put('�', 1); return i + 1 }
            val b1 = b[i + 1].toInt() and 0xFF
            val okSecond = when (x) {
                0xE0 -> b1 in 0xA0..0xBF
                0xED -> b1 in 0x80..0x9F
                0xF0 -> b1 in 0x90..0xBF
                0xF4 -> b1 in 0x80..0x8F
                else -> b1 in 0x80..0xBF
            }
            if (!okSecond) { put('�', 1); return i + 1 }
            for (k in 2 until need) {
                if ((b[i + k].toInt() and 0xC0) != 0x80) { put('�', 1); return i + 1 }
            }
            var cp = x and (0xFF shr (need + 1))
            for (k in 1 until need) cp = (cp shl 6) or (b[i + k].toInt() and 0x3F)
            if (cp > 0xFFFF) {
                put(Character.highSurrogate(cp), need)
                put(Character.lowSurrogate(cp), 0)
            } else {
                put(cp.toChar(), need)
            }
            return i + need
        }
    }
}
