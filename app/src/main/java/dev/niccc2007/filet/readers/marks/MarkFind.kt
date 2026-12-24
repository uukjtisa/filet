package dev.niccc2007.filet.readers.marks

/**
 * Finds a highlight's words again in any telling of the same document. Pure.
 *
 * Two tellings differ in what lies between the letters: where a line ends, a soft hyphen, a tab for a
 * cell, a ligature drawn as one letter. So both sides are brought down to their [plain] letters first,
 * and what is found is put back onto the text it was looked for in. `filet-marks.js` does the same for
 * the pages, letter for letter; `MarkFindTest` and `tools/check-marks.mjs` hold the two to one table.
 */
object MarkFind {

    /** How many plain letters are kept on either side. Enough to tell two rows of a table apart. */
    const val CONTEXT = 48

    /** What isn't a letter of the text: spaces, line ends, and every hyphen, since a line may end in one. */
    private fun skipped(c: Char): Boolean =
        c.isWhitespace() || c == '\u00a0' || c == '-' || c == '\u00ad' || c in '\u2010'..'\u2012' || c in '\u200b'..'\u200f' ||
            c == '\u202f' || c == '\u2060' || c == '\ufeff' || c == '\ufffc' || c < ' '

    private val LIGATURES = mapOf('\ufb00' to "ff", '\ufb01' to "fi", '\ufb02' to "fl", '\ufb03' to "ffi", '\ufb04' to "ffl", '\ufb05' to "st", '\ufb06' to "st")

    fun plain(text: String): String = Letters(text).plain

    /** A text and its plain letters, each knowing where it came from. */
    class Letters(val text: String) {
        val plain: String
        private val from: IntArray

        init {
            val out = StringBuilder(text.length)
            var at = IntArray(text.length + 8)
            fun put(c: Char, i: Int) {
                if (out.length == at.size) at = at.copyOf(at.size * 2)
                at[out.length] = i
                out.append(c)
            }
            for ((i, c) in text.withIndex()) {
                if (skipped(c)) continue
                val lig = LIGATURES[c]
                if (lig != null) lig.forEach { put(it, i) } else put(c, i)
            }
            plain = out.toString()
            from = at
        }

        /** The stretch of [text] that plain letters [a] until [b] stand in. */
        fun range(a: Int, b: Int): IntRange = from[a]..from[b - 1]

        /** How many plain letters stand before letter [at] of [text]. */
        fun until(at: Int): Int {
            var lo = 0
            var hi = plain.length
            while (lo < hi) {
                val m = (lo + hi) / 2
                if (from[m] < at) lo = m + 1 else hi = m
            }
            return lo
        }
    }

    /** The plain letters on either side of [range] in [letters], as a [Mark] keeps them. */
    fun contextOf(letters: Letters, range: IntRange): Pair<String, String> {
        val a = letters.until(range.first)
        val b = letters.until(range.last + 1)
        return letters.plain.substring((a - CONTEXT).coerceAtLeast(0), a) to letters.plain.substring(b, (b + CONTEXT).coerceAtMost(letters.plain.length))
    }

    /** Every place [words] stand in [letters]. */
    fun all(letters: Letters, words: String, most: Int): List<IntRange> {
        val want = plain(words)
        if (want.isEmpty()) return emptyList()
        val out = ArrayList<IntRange>()
        var at = letters.plain.indexOf(want)
        while (at >= 0 && out.size < most) {
            out += letters.range(at, at + want.length)
            at = letters.plain.indexOf(want, at + 1)
        }
        return out
    }

    /** Where [m] is in [letters], or null when its words aren't there any more. */
    fun find(letters: Letters, m: Mark): IntRange? {
        val want = plain(m.words)
        if (want.isEmpty()) return null
        var best = -1
        var bestFit = -1
        var bestFar = Float.MAX_VALUE
        var at = letters.plain.indexOf(want)
        while (at >= 0) {
            val fit = fit(letters.plain, at, at + want.length, m)
            val far = kotlin.math.abs(at.toFloat() / letters.plain.length.coerceAtLeast(1) - m.share)
            if (fit > bestFit || fit == bestFit && far < bestFar) { best = at; bestFit = fit; bestFar = far }
            at = letters.plain.indexOf(want, at + 1)
        }
        if (best < 0) return null
        // A word or two that turns up somewhere else entirely is not the one that was marked.
        if (want.length < SURE && bestFit == 0 && (m.before.isNotEmpty() || m.after.isNotEmpty())) return null
        return letters.range(best, best + want.length)
    }

    /** How many letters on either side agree. */
    private fun fit(plain: String, a: Int, b: Int, m: Mark): Int {
        var n = 0
        while (n < m.before.length && a - 1 - n >= 0 && plain[a - 1 - n] == m.before[m.before.length - 1 - n]) n++
        var k = 0
        while (k < m.after.length && b + k < plain.length && plain[b + k] == m.after[k]) k++
        return n + k
    }

    /** This many plain letters are enough to be known by themselves. */
    private const val SURE = 12
}
