package dev.niccc2007.filet.handlers

/**
 * Where you are in a file, carried from one way of showing it to the next: Page, Code, Hex.
 *
 * Bug identified here: every mode opened at its own top, so switching from a page read halfway
 * down to its source, or from the source to its bytes, threw the place away. The modes count in
 * different things (a page in blocks, the source in lines, the bytes in rows of sixteen), so the
 * place travels as something all of them can name: a line of the source, or a byte of the file.
 * A web page has neither, so it travels as how far down it is, which is close but not exact.
 *
 * Bytes are counted as UTF-8, which is how the text screen reads every file (`readText`).
 */
object ModePlace {

    /** The byte offset where [line] (0-based) starts in [text]. Past the end, the text's length. */
    fun byteOfLine(text: CharSequence, line: Int): Long {
        if (line <= 0) return 0L
        var bytes = 0L
        var seen = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            bytes += widthOf(text, i)
            if (Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) i++
            i++
            if (c == '\n' && ++seen == line) return bytes
        }
        return bytes
    }

    /** The line (0-based) that byte [offset] of [text] falls on. */
    fun lineOfByte(text: CharSequence, offset: Long): Int {
        if (offset <= 0L) return 0
        var bytes = 0L
        var line = 0
        var i = 0
        while (i < text.length && bytes < offset) {
            val c = text[i]
            bytes += widthOf(text, i)
            if (Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) i++
            i++
            if (c == '\n' && bytes <= offset) line++
        }
        return line
    }

    /**
     * The block [line] is in: the last one whose source starts at or before it. [lines] is the
     * starting line of each block, in order, as `Doc.lines` keeps them; -1 when there are none.
     */
    fun blockOfLine(lines: List<Int>, line: Int): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.size - 1
        var best = 0
        // another binary search. they pile up
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid] <= line) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return best
    }

    /** The line [fraction] of the way through [count] lines. */
    fun lineOfFraction(fraction: Float, count: Int): Int =
        if (count <= 1) 0 else (fraction.coerceIn(0f, 1f) * (count - 1)).toInt()

    /** How far through [count] lines [line] is, from 0 to 1. */
    fun fractionOfLine(line: Int, count: Int): Float =
        if (count <= 1) 0f else (line.toFloat() / (count - 1)).coerceIn(0f, 1f)

    /**
     * A place handed from one screen to the next when the mode changes to or from Hex, which is a
     * different screen: a byte of the file, by file. Taken once, by the screen that opens.
     */
    private val carried = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun carry(path: String, byte: Long) {
        carried[path] = byte.coerceAtLeast(0L)
    }

    fun take(path: String): Long? = carried.remove(path)

    /** The UTF-8 width of the character at [i]; a surrogate pair is counted once, as four. */
    private fun widthOf(text: CharSequence, i: Int): Int {
        val c = text[i]
        return when {
            c.code < 0x80 -> 1
            c.code < 0x800 -> 2
            Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1]) -> 4
            else -> 3
        }
    }
}
