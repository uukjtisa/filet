package dev.niccc2007.filet.text.big

import java.util.regex.MatchResult
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Search through a whole big document, a megabyte at a time, without holding it.
 *
 * Each megabyte is decoded with the last [OVERLAP] characters of the one before in front of it,
 * so a match that straddles two reads is found whole; a match is only reported once the text after
 * it has been read, and never twice. A literal match can be any length up to the overlap, and so
 * can a regular expression's; a regex match longer than [OVERLAP] characters is not found, which
 * is the one limit of reading in parts and is said in the help, not worked around.
 *
 * Offsets are document bytes, worked out as the text is walked, so a hit is exact in UTF-8 and
 * UTF-16 alike.
 */
class BigSearch(private val doc: Pieces, private val enc: BigEncoding) {

    data class Query(
        val text: String,
        val matchCase: Boolean = false,
        val regex: Boolean = false,
        val wholeWord: Boolean = false,
    ) {
        fun pattern(): Pattern {
            val body = if (regex) text else Pattern.quote(text)
            val word = if (wholeWord) "(?<![\\p{L}\\p{N}_])(?:$body)(?![\\p{L}\\p{N}_])" else body
            val flags = if (matchCase) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
            return Pattern.compile(word, flags or Pattern.MULTILINE)
        }
    }

    /**
     * Walks the document from [from], calling [onHit] with each match's document range and the
     * match itself, in order, until [onHit] returns false, [stop] says so or the end is reached.
     * [progress] hears how far it has read. True when it read to the end.
     */
    fun run(
        q: Query,
        from: Long = 0,
        progress: (Long) -> Unit = {},
        stop: () -> Boolean = { false },
        onHit: (start: Long, end: Long, match: MatchResult) -> Boolean,
    ): Boolean {
        if (q.text.isEmpty()) return true
        val pattern = q.pattern()
        val len = doc.length
        val buf = ByteArray(CHUNK)
        var pos = from
        var tail = ""
        var tailStart = from
        var skipUntil = 0 // in the joined text: matches before this were reported already
        // search a 4 gb file. go. i believe in you
        while (!stop()) {
            val want = minOf(CHUNK.toLong(), len - pos).toInt()
            val n = if (want > 0) doc.read(pos, buf, 0, want) else 0
            val last = pos + n >= len
            val whole = if (last) n else enc.wholeEnd(buf, n, pos)
            val text = tail + enc.decode(buf, 0, whole)
            val base = tailStart
            val limit = if (last) text.length else maxOf(0, text.length - OVERLAP)
            val m: Matcher = pattern.matcher(text)
            var cursorChar = 0
            var cursorByte = base
            fun byteAt(ci: Int): Long {
                while (cursorChar < ci) {
                    val cp = Character.codePointAt(text, cursorChar)
                    cursorByte += enc.bytesOf(cp)
                    cursorChar += Character.charCount(cp)
                }
                return cursorByte
            }
            var at = skipUntil
            var reportedTo = skipUntil
            while (at <= text.length && m.find(at)) {
                val s = m.start()
                val e = m.end()
                if (s >= limit && !last) break
                if (e == s) { at = s + 1; continue }
                val bs = byteAt(s)
                val be = byteAt(e)
                if (!onHit(bs, be, m.toMatchResult())) return false
                reportedTo = e
                at = e
            }
            progress(minOf(len, pos + n))
            if (last) return true
            // Keep the last OVERLAP characters (never half a pair) for the next read.
            var cut = limit
            if (cut > 0 && cut < text.length && Character.isLowSurrogate(text[cut])) cut--
            val newTailStart = byteAt(cut)
            tail = text.substring(cut)
            tailStart = newTailStart
            skipUntil = maxOf(0, reportedTo - cut)
            pos += whole
        }
        return false
    }

    companion object {
        const val CHUNK = 1 shl 20
        // overlap so we don't miss one at the cut
        const val OVERLAP = 4096

        /**
         * [replacement] for [m] as a regular expression's replace writes it: `$1` is a group,
         * `\$` a dollar sign. A literal search uses the replacement as typed.
         */
        fun expand(m: MatchResult, replacement: String, regex: Boolean): String {
            if (!regex) return replacement
            val sb = StringBuilder()
            var i = 0
            while (i < replacement.length) {
                val c = replacement[i]
                when {
                    c == '\\' && i + 1 < replacement.length -> { sb.append(replacement[i + 1]); i += 2 }
                    c == '$' && i + 1 < replacement.length && replacement[i + 1].isDigit() -> {
                        var j = i + 1
                        var g = 0
                        while (j < replacement.length && replacement[j].isDigit() && g * 10 + (replacement[j] - '0') <= m.groupCount()) {
                            g = g * 10 + (replacement[j] - '0')
                            j++
                        }
                        if (j == i + 1) { sb.append(c); i++ } else { sb.append(m.group(g) ?: ""); i = j }
                    }
                    else -> { sb.append(c); i++ }
                }
            }
            return sb.toString()
        }
    }
}
