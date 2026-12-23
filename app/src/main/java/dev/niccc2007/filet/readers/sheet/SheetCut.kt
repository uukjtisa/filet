package dev.niccc2007.filet.readers.sheet

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A copy of a workbook holding only the first rows of its long sheets, to show and use while the whole
 * of it is read. Pure.
 *
 * The engine hands a sheet over a hundred rows at a time, and nothing can be drawn before the last of
 * them: sixteen seconds for 20,000 rows on a mid-range phone. The first rows alone look the same, as
 * long as no colour in them is worked out from the rows below ([BELOW]). A workbook that has any, or
 * that isn't understood, is not cut, and only loses the head start.
 */
object SheetCut {

    /** Rows kept of each sheet: several screens to move about in, and read in a moment. */
    const val ROWS = 300

    /** Rows left out in all, below which the copy isn't worth making. */
    private const val WORTH = 1_500

    /** The most of one part that is held, and of the whole copy. */
    private const val MOST = 12 * 1024 * 1024

    private const val WORDS = "xl/sharedStrings.xml"
    // which file in the zip is the real sheet
    private val SHEET = Regex("""xl/worksheets/[^/]+\.xml""")

    /** Marks worked out over a range, whose colours need rows that aren't in the copy. */
    private val BELOW = Regex("""type="(colorScale|dataBar|iconSet|top10|aboveAverage|duplicateValues|uniqueValues)"|<(\w+:)?(sparklineGroups?|dataBar|iconSet|colorScale)\b""")
    private val RULE = Regex("""<(?:\w+:)?(?:formula|f)>([^<]*)<""")
    private val WORD = Regex("""<c\b[^>]*\bt="s"[^>]*>(?:<f\b[^>]*/>|<f\b[^>]*>[^<]*</f>)?<v>(\d+)</v>""")

    /** The copy, or null when the file may not be cut, is too short to be worth it, or can't be read. */
    fun of(xlsx: InputStream, rows: Int = ROWS, worth: Int = WORTH): ByteArray? = runCatching {
        val parts = LinkedHashMap<String, ByteArray>()
        var left = 0
        var word = -1
        var held = 0L
        ZipInputStream(xlsx.buffered(64 * 1024)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val bytes = if (SHEET.matches(e.name)) {
                    val s = sheet(z, rows) ?: return null
                    if (s.left > 0 && !allowed(s.rest)) return null
                    left += s.left
                    WORD.findAll(s.bytes.toString(Charsets.UTF_8)).forEach { m -> word = maxOf(word, m.groupValues[1].toInt()) }
                    s.bytes
                } else {
                    Copy(z).all() ?: return null
                }
                held += bytes.size
                if (held > 2L * MOST || parts.put(e.name, bytes) != null) return null
            }
        }
        if (left < worth) return null
        parts[WORDS]?.let { parts[WORDS] = words(it, word + 1) }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.setLevel(1)
            for ((name, bytes) in parts) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        out.toByteArray()
    }.getOrNull()

    /** @param rest what stands after the rows. @param left how many rows were left out. */
    internal class Sheet(val bytes: ByteArray, val rest: String, val left: Int)

    /** Whether nothing after the rows colours the first of them by those left out. */
    internal fun allowed(rest: String): Boolean = !BELOW.containsMatchIn(rest) &&
        RULE.findAll(rest).none { ':' in it.groupValues[1] }

    /** A sheet with its first [rows] rows, or as it is when it has no more. Null for one too large to hold. */
    internal fun sheet(from: InputStream, rows: Int): Sheet? {
        val c = Copy(from)
        // Written with a prefix, or with nothing in it, neither is found: it is then all copied, and not cut.
        if (c.copy(ROW, END, rows) != ROW) return c.finish()?.let { Sheet(it, "", 0) }
        val left = c.skip(ROW, END) ?: return null
        val at = c.size()
        val all = c.finish() ?: return null
        return Sheet(all, String(all, at, all.size - at, Charsets.UTF_8), left)
    }

    /** The first [count] texts of a workbook's list of them. */
    internal fun words(all: ByteArray, count: Int): ByteArray {
        val s = all.toString(Charsets.UTF_8)
        var at = s.indexOf("<si")
        if (at < 0) return all
        repeat(count) {
            val tag = s.indexOf('>', at)
            if (tag < 0) return all
            val end = if (s[tag - 1] == '/') tag + 1 else s.indexOf("</si>", tag).let { if (it < 0) return all else it + 5 }
            at = s.indexOf("<si", end)
            if (at < 0) return all
        }
        return (s.substring(0, at) + "</sst>").toByteArray(Charsets.UTF_8)
    }

    private const val ROW = "</row>"
    private const val LESS = '<'.code.toByte()
    private const val END = "</sheetData>"

    /** Reads a part a piece at a time, keeping what it is told to: a long sheet is far larger than its first rows. */
    private class Copy(private val from: InputStream) {
        private val out = ByteArrayOutputStream()
        private val buf = ByteArray(64 * 1024)
        private var at = 0
        private var n = 0
        private var full = false

        fun size() = out.size()

        private fun more(): Boolean {
            if (at < n) return true
            at = 0
            n = from.read(buf).coerceAtLeast(0)
            return n > 0
        }

        private fun keep(start: Int, end: Int) {
            if (out.size() + (end - start) > MOST) full = true else out.write(buf, start, end - start)
        }

        /** Keeps everything up to the [count]th [one], or up to [last]. Which of them it stopped at, or null at the end. */
        fun copy(one: String, last: String, count: Int): String? {
            var a = 0
            var b = 0
            var seen = 0
            // 300 rows is plenty. nobody reads row 19000
            while (more() && !full) {
                val start = at
                while (at < n) {
                    if (a + b == 0) { at = tag(); if (at == n) break }
                    val c = buf[at++].toInt().toChar()
                    a = step(one, a, c)
                    b = step(last, b, c)
                    val hit = if (b == last.length) last else if (a == one.length && ++seen == count) one else null
                    if (a == one.length) a = 0
                    if (hit != null) { keep(start, at); return hit }
                }
                keep(start, at)
            }
            return null
        }

        /** Leaves everything out up to [last], which is kept. How many [one]s went with it, or null if it never came. */
        fun skip(one: String, last: String): Int? {
            var a = 0
            var b = 0
            var seen = 0
            // the rest of the file, unread and unloved
            while (more()) while (at < n) {
                if (a + b == 0) { at = tag(); if (at == n) break }
                val c = buf[at++].toInt().toChar()
                a = step(one, a, c)
                b = step(last, b, c)
                if (a == one.length) { a = 0; seen++ }
                if (b == last.length) { out.write(last.toByteArray()); return seen }
            }
            return null
        }

        /** The rest too, and all that was kept. Null when it is too much. */
        fun finish(): ByteArray? {
            while (!full && more()) { keep(at, n); at = n }
            return if (full) null else out.toByteArray()
        }

        fun all(): ByteArray? = finish()

        /** Where the next tag begins in what is read, or its end. Most of a sheet is not tags, and it is long. */
        private fun tag(): Int {
            val b = buf
            var i = at
            while (i < n && b[i] != LESS) i++
            return i
        }

        // Each begins with the only '<' in it, so a miss can start again at once.
        private fun step(word: String, j: Int, c: Char): Int = if (c == word[j]) j + 1 else if (c == '<') 1 else 0
    }
}
