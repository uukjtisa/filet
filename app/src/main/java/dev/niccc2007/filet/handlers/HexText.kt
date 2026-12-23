package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.text.Clusters

/**
 * What the hex editor's text column shows for one row: each character drawn whole, over the cells
 * of the bytes it is made of. Pure, so the decoding and the cell arithmetic are tested off the
 * device.
 *
 * Bug identified here: the column showed a byte as itself when it was 32 to 126 and as a dot
 * otherwise. Every byte of a UTF-8 Hindi, Thai, Arabic or Chinese character is above 127, so text
 * in those scripts was a run of dots, and a UTF-16 file was every other letter with a dot between.
 *
 * Decoding byte by byte cannot be fixed by drawing each code point in its first cell either: a
 * Devanagari syllable such as "क्षि" is four code points, and a vowel sign or a virama drawn alone
 * is drawn with the dotted circle a font gives a mark with no base. So the column is cut into
 * characters as a reader sees them ([Clusters], the text editor's rules), and each is drawn once,
 * centred over all of its bytes. The bytes stay one cell each, so taps, the caret, the selection and
 * the hex column keep their arithmetic.
 *
 * Characters are drawn in byte order, left to right, whatever the script's own direction: the
 * column is a map of the bytes, and an Arabic word drawn right to left would put its letters over
 * the wrong bytes. Each is drawn on its own, so Arabic letters take their standalone shapes.
 *
 * A character that starts in one row and ends in the next is drawn in the row it starts in; its
 * cells in the next row are [Line.carried]. That is why a row is decoded with [CONTEXT] bytes
 * either side of it.
 */
internal object HexText {

    /** How the column reads the bytes. */
    enum class Encoding(val label: String, val unit: Int) {
        UTF8("UTF-8", 1),
        UTF16LE("UTF-16 LE", 2),
        UTF16BE("UTF-16 BE", 2),

        /** One byte, one cell: 32 to 126 as themselves, the rest a dot. What the column always was. */
        ASCII("ASCII", 1),
    }

    /**
     * Bytes read either side of a row. A character longer than this (an emoji family runs to 25
     * bytes in UTF-8) that crosses a row's edge is cut there; a multiple of every [Encoding.unit],
     * so a UTF-16 window starts on a unit.
     */
    const val CONTEXT = 32

    // invisible glue between emojis
    private const val ZWJ = 0x200D
    private const val ZWNJ = 0x200C

    /** The encoding a file's first bytes name by their byte order mark, or UTF-8 when they name none. */
    fun guess(head: ByteArray): Encoding {
        if (head.size >= 2) {
            val a = head[0].toInt() and 0xFF
            val b = head[1].toInt() and 0xFF
            if (a == 0xFF && b == 0xFE) return Encoding.UTF16LE
            if (a == 0xFE && b == 0xFF) return Encoding.UTF16BE
        }
        return Encoding.UTF8
    }

    /**
     * One character of a row.
     *
     * @param from the cell of its first byte in the row.
     * @param to the cell of its last byte in the row, inclusive; the row's last cell when it runs on
     *   into the next row ([runsOn]).
     */
    data class Glyph(val from: Int, val to: Int, val text: String, val runsOn: Boolean = false) {
        val cells: Int get() = to - from + 1

        /** One ASCII character in one cell: drawn as part of the row's own monospaced line. */
        val plain: Boolean get() = from == to && text.length == 1 && text[0].code in 0x20..0x7E
    }

    /**
     * One row's text column.
     *
     * @param glyphs its characters, in order.
     * @param carried how many cells at its start belong to a character drawn in the row above.
     * @param count the row's bytes; every cell that is neither carried nor under a glyph is not
     *   text, and shows a dot.
     */
    class Line(val glyphs: List<Glyph>, val carried: Int, val count: Int) {

        /**
         * The column as one character per cell, for the row's monospaced line: a plain glyph as
         * itself, a cell another character is drawn over as a space, anything else as a dot.
         */
        fun column(): CharArray {
            val out = CharArray(count) { '.' }
            for (i in 0 until minOf(carried, count)) out[i] = ' '
            for (g in glyphs) {
                if (g.plain) out[g.from] = g.text[0] else for (i in g.from..g.to) out[i] = ' '
            }
            return out
        }

        /** The glyph drawn over cell [cell], or null when it is a dot or carried. */
        fun glyphAt(cell: Int): Glyph? = glyphs.firstOrNull { cell in it.from..it.to }
    }

    /** One decoded unit: [len] bytes from [at], read as [cp], or -1 where the bytes are not text. */
    private class Piece(val at: Int, val len: Int, val cp: Int)

    /**
     * The text column of the row at [rowStart] in [window], [count] bytes long. [window] holds up to
     * [CONTEXT] bytes before the row and after it, as the file has them (or as edited).
     */
    fun line(window: ByteArray, rowStart: Int, count: Int, encoding: Encoding): Line {
        val end = rowStart + count
        val units = decode(window, encoding)
        val glyphs = ArrayList<Glyph>()
        var carried = 0
        var i = 0
        // emojis are four letters in a coat
        while (i < units.size) {
            val u = units[i]
            if (!shows(u.cp)) {
                i++
                continue
            }
            // A run of text, cut into characters as a reader sees them.
            var j = i
            val sb = StringBuilder()
            val owner = ArrayList<Int>()
            while (j < units.size && shows(units[j].cp)) {
                val before = sb.length
                sb.appendCodePoint(units[j].cp)
                repeat(sb.length - before) { owner += j }
                j++
            }
            var s = 0
            while (s < sb.length) {
                val e = Clusters.end(sb, s)
                val first = units[owner[s]]
                val last = units[owner[e - 1]]
                val lo = first.at
                val hi = last.at + last.len - 1
                val text = sb.substring(s, e)
                when {
                    hi < rowStart || lo >= end -> {}
                    lo < rowStart -> carried = minOf(hi, end - 1) - rowStart + 1
                    visible(text) -> glyphs += Glyph(lo - rowStart, minOf(hi, end - 1) - rowStart, text, runsOn = hi >= end)
                }
                s = e
            }
            i = j
        }
        return Line(glyphs, carried, count)
    }

    /**
     * The code point the byte at [index] of [window] is part of ("U+0915"), or null when the byte
     * is not part of one beyond ASCII. For the status line.
     */
    fun codePointsAt(window: ByteArray, index: Int, encoding: Encoding): String? {
        if (index !in window.indices) return null
        val units = decode(window, encoding)
        val u = units.firstOrNull { index in it.at until it.at + it.len } ?: return null
        if (!shows(u.cp) || u.cp < 0x80) return null
        return "U+%04X".format(u.cp)
    }

    /** Whether a decoded unit is drawn: text, not a control, a gap in Unicode or a private code. */
    private fun shows(cp: Int): Boolean {
        if (cp < 0x20 || cp == 0x7F) return false
        return when (Character.getType(cp)) {
            Character.CONTROL.toInt(),
            Character.UNASSIGNED.toInt(),
            Character.SURROGATE.toInt(),
            Character.PRIVATE_USE.toInt(),
            Character.LINE_SEPARATOR.toInt(),
            Character.PARAGRAPH_SEPARATOR.toInt(),
            -> false
            // Joiners and the tags of a flag are part of the character around them; a byte order
            // mark, a soft hyphen or a direction mark draws nothing, so it is shown as not text.
            Character.FORMAT.toInt() -> cp == ZWJ || cp == ZWNJ || cp in 0xE0020..0xE007F
            else -> true
        }
    }

    /** Whether a character draws anything: one made only of joiners and tags does not. */
    private fun visible(text: String): Boolean {
        var k = 0
        while (k < text.length) {
            val cp = text.codePointAt(k)
            if (Character.getType(cp) != Character.FORMAT.toInt()) return true
            k += Character.charCount(cp)
        }
        return false
    }

    private fun decode(w: ByteArray, encoding: Encoding): List<Piece> = when (encoding) {
        Encoding.UTF8 -> utf8(w)
        Encoding.UTF16LE -> utf16(w, little = true)
        Encoding.UTF16BE -> utf16(w, little = false)
        Encoding.ASCII -> List(w.size) { Piece(it, 1, (w[it].toInt() and 0xFF).takeIf { b -> b < 0x80 } ?: -1) }
    }

    /**
     * Strict UTF-8: an overlong form, an encoded surrogate, a value past U+10FFFF or a sequence cut
     * short is not text, one byte at a time, so the bytes after it are read afresh.
     */
    private fun utf8(w: ByteArray): List<Piece> {
        val out = ArrayList<Piece>(w.size)
        var i = 0
        fun b(k: Int) = w[k].toInt() and 0xFF
        fun cont(k: Int, lo: Int = 0x80, hi: Int = 0xBF) = k < w.size && b(k) in lo..hi
        while (i < w.size) {
            val c = b(i)
            val n = when {
                c < 0x80 -> 1
                c in 0xC2..0xDF && cont(i + 1) -> 2
                c == 0xE0 && cont(i + 1, 0xA0) && cont(i + 2) -> 3
                c in 0xE1..0xEC && cont(i + 1) && cont(i + 2) -> 3
                c == 0xED && cont(i + 1, hi = 0x9F) && cont(i + 2) -> 3
                c in 0xEE..0xEF && cont(i + 1) && cont(i + 2) -> 3
                c == 0xF0 && cont(i + 1, 0x90) && cont(i + 2) && cont(i + 3) -> 4
                c in 0xF1..0xF3 && cont(i + 1) && cont(i + 2) && cont(i + 3) -> 4
                c == 0xF4 && cont(i + 1, hi = 0x8F) && cont(i + 2) && cont(i + 3) -> 4
                else -> 0
            }
            if (n == 0) {
                out += Piece(i, 1, -1)
                i++
                continue
            }
            val cp = when (n) {
                1 -> c
                2 -> (c and 0x1F shl 6) or (b(i + 1) and 0x3F)
                3 -> (c and 0x0F shl 12) or (b(i + 1) and 0x3F shl 6) or (b(i + 2) and 0x3F)
                else -> (c and 0x07 shl 18) or (b(i + 1) and 0x3F shl 12) or (b(i + 2) and 0x3F shl 6) or (b(i + 3) and 0x3F)
            }
            out += Piece(i, n, cp)
            i += n
        }
        return out
    }

    /** UTF-16 from the window's first byte, which is on a unit. A lone surrogate is not text. */
    private fun utf16(w: ByteArray, little: Boolean): List<Piece> {
        val out = ArrayList<Piece>(w.size / 2 + 1)
        fun unit(k: Int): Int {
            val a = w[k].toInt() and 0xFF
            val b = w[k + 1].toInt() and 0xFF
            return if (little) a or (b shl 8) else (a shl 8) or b
        }
        var i = 0
        while (i + 1 < w.size) {
            val u = unit(i)
            if (u in 0xD800..0xDBFF && i + 3 < w.size) {
                val l = unit(i + 2)
                if (l in 0xDC00..0xDFFF) {
                    out += Piece(i, 4, Character.toCodePoint(u.toChar(), l.toChar()))
                    i += 4
                    continue
                }
            }
            out += Piece(i, 2, if (u in 0xD800..0xDFFF) -1 else u)
            i += 2
        }
        // An odd byte at the end of the file is half a unit.
        if (i < w.size) out += Piece(i, 1, -1)
        return out
    }
}
