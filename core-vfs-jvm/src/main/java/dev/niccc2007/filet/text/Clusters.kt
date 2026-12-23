package dev.niccc2007.filet.text

/**
 * Where one character, as a reader sees it, starts and ends: a consonant with its vowel signs and
 * the conjunct it joins, an emoji with its skin tone and the ones joined to it, a flag. Pure, so
 * the rules are tested off the device.
 *
 * Bug identified here: the editor's highlighter walked the text one UTF-16 unit at a time and gave
 * anything that was not a letter, a digit or a space a span of its own. A vowel sign or a virama
 * in Hindi, Bangla or Baybayin is a combining mark, not a letter, so each one was cut away from its
 * consonant and drawn alone, with the dotted circle a font draws for a mark that has no base, and
 * the conjuncts came apart. The same walk split an emoji between its two halves and broke joined
 * sequences. A span is drawn as one run of text, so a run boundary inside a character is a broken
 * character; spans and wrapped rows now start only where [boundary] says a character starts.
 *
 * The rules are those of Unicode's extended grapheme clusters (UAX #29) that change what is drawn:
 * a mark, a joiner or a variation selector belongs to the character before it (GB9, GB9a); what
 * follows a zero-width joiner belongs to what precedes it (GB11); regional indicators pair into
 * flags (GB12, GB13); a consonant after a virama belongs to the conjunct (GB9c). A line break is
 * always a boundary, because the editor's lines end there.
 *
 * Every place the app cuts, marks or measures text it did not write itself goes through here: a
 * search highlight, a label cut to fit a launcher, a name cut to fit a network name's bytes. A cut
 * anywhere else is a cut through the middle of a Hindi syllable or an emoji. In the base module so
 * search, the network code and the desktop tool use the same rules as the editor.
 */
object Clusters {
    private const val ZWJ = 0x200D
    private const val ZWNJ = 0x200C

    /**
     * The viramas that join the consonant after them into a conjunct: the Indic scripts, Sinhala,
     * Baybayin and its neighbours, Myanmar and Khmer.
     */
    private val LINKERS = setOf(
        0x094D, 0x09CD, 0x0A4D, 0x0ACD, 0x0B4D, 0x0BCD, 0x0C4D, 0x0CCD, 0x0D4D, 0x0DCA,
        0x1039, 0x1714, 0x1715, 0x1734, 0x17D2, 0x1A60, 0x1B44, 0xA806, 0xA8C4, 0xA9C0,
    )

    /** Whether [cp] always belongs to the character before it. */
    fun extends(cp: Int): Boolean {
        when (Character.getType(cp)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            -> return true
        }
        return cp == ZWJ || cp == ZWNJ ||
            cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF || // variation selectors
            cp in 0x1F3FB..0x1F3FF || // skin tones
            cp in 0xE0020..0xE007F // tag characters, as in the flags of England and Scotland
    }

    private fun regional(cp: Int) = cp in 0x1F1E6..0x1F1FF

    /** Whether a character starts at [at] in [text]. Nothing may be cut where this is false. */
    fun boundary(text: CharSequence, at: Int): Boolean {
        if (at <= 0 || at >= text.length) return true
        val c = text[at]
        val p = text[at - 1]
        if (c == '\n' || c == '\r' || p == '\n' || p == '\r') return true
        if (Character.isLowSurrogate(c) && Character.isHighSurrogate(p)) return false
        val cp = Character.codePointAt(text, at)
        if (extends(cp)) return false
        val before = Character.codePointBefore(text, at)
        if (before == ZWJ) return false
        if (before in LINKERS && Character.isLetter(cp)) return false
        if (regional(cp) && regional(before)) {
            // Flags pair from the first indicator in a run: a boundary only after an even count.
            var count = 0
            var j = at
            // back up to where the letter really starts
            while (j > 0) {
                val b = Character.codePointBefore(text, j)
                if (!regional(b)) break
                count++
                j -= Character.charCount(b)
            }
            return count % 2 == 0
        }
        return true
    }

    /** The end of the character that starts at [at]. */
    fun end(text: CharSequence, at: Int): Int {
        var j = at + 1
        while (j < text.length && !boundary(text, j)) j++
        return j
    }

    /** The start of the character that holds [at], never below [floor]. */
    fun start(text: CharSequence, at: Int, floor: Int = 0): Int {
        var j = at
        while (j > floor && !boundary(text, j)) j--
        return j
    }

    /**
     * [range] widened to whole characters: a highlight that starts or ends inside one would draw
     * its two halves as two runs, which splits a conjunct and draws a vowel sign alone. Clamped to
     * [text]; an empty or inverted range comes back as it was.
     */
    fun snap(text: CharSequence, range: IntRange): IntRange {
        if (range.isEmpty() || text.isEmpty()) return range
        val first = start(text, range.first.coerceIn(0, text.length - 1))
        var end = (range.last + 1).coerceIn(0, text.length)
        while (end < text.length && !boundary(text, end)) end++
        return first until end
    }

    /** The longest start of [text] made of whole characters and at most [max] UTF-16 units. */
    fun take(text: String, max: Int): String {
        if (text.length <= max) return text
        if (max <= 0) return ""
        return text.substring(0, start(text, max))
    }

    /** The longest end of [text] made of whole characters and at most [max] UTF-16 units. */
    fun takeLast(text: String, max: Int): String {
        if (text.length <= max) return text
        if (max <= 0) return ""
        var from = text.length - max
        while (from < text.length && !boundary(text, from)) from++
        return text.substring(from)
    }

    /**
     * [text] cut to [max] characters with [mark] after it when it was longer, the mark counted in
     * the [max]: a title that must fit a field. Whole characters only.
     */
    fun ellipsize(text: String, max: Int, mark: String = "…"): String =
        if (text.length <= max) text else take(text, max - mark.length) + mark

    /**
     * The longest start of [text] made of whole characters whose UTF-8 form is at most [maxBytes]
     * bytes: for a name with a ceiling in bytes, such as a network service's 63. A Devanagari or
     * Chinese character is three bytes, so a count in characters overshoots it threefold.
     */
    fun takeBytes(text: String, maxBytes: Int): String {
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val e = end(text, i)
            val n = utf8Length(text, i, e)
            if (bytes + n > maxBytes) break
            bytes += n
            i = e
        }
        return text.substring(0, i)
    }

    private fun utf8Length(text: String, from: Int, to: Int): Int {
        var n = 0
        var i = from
        while (i < to) {
            val cp = Character.codePointAt(text, i)
            n += when {
                cp < 0x80 -> 1
                cp < 0x800 -> 2
                cp < 0x10000 -> 3
                else -> 4
            }
            i += Character.charCount(cp)
        }
        return n
    }

    /** The first character of [text], whole, or "" for an empty one. */
    fun first(text: String): String = if (text.isEmpty()) "" else text.substring(0, end(text, 0))

    /**
     * Whether the code unit at [i] belongs to a word: a letter or digit, a mark or joiner on one
     * (a Devanagari vowel sign is a mark, not a letter, and a word is not cut at it), or the
     * second half of a letter outside the basic plane.
     */
    fun inWord(text: CharSequence, i: Int): Boolean {
        val c = text[i]
        if (Character.isLowSurrogate(c) && i > 0 && Character.isHighSurrogate(text[i - 1])) return inWord(text, i - 1)
        val cp = Character.codePointAt(text, i)
        if (Character.isLetterOrDigit(cp)) return true
        if (cp == 0x200D || cp == 0x200C) return i > 0 && inWord(text, i - 1)
        return when (Character.getType(cp)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            -> true
            else -> false
        }
    }

    /**
     * Whether [text] holds a script whose letters join each other (Arabic, Syriac, N'Ko,
     * Mongolian and their kin). A change of weight inside one of its words splits the word into
     * two runs, and the letters either side of the split lose their joined shapes, so a highlight
     * in such text is drawn with a wash alone.
     */
    fun joins(text: CharSequence): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            if (cp >= 0x0600) {
                when (Character.UnicodeScript.of(cp)) {
                    Character.UnicodeScript.ARABIC,
                    Character.UnicodeScript.SYRIAC,
                    Character.UnicodeScript.NKO,
                    Character.UnicodeScript.MONGOLIAN,
                    Character.UnicodeScript.MANDAIC,
                    Character.UnicodeScript.ADLAM,
                    Character.UnicodeScript.HANIFI_ROHINGYA,
                    Character.UnicodeScript.PHAGS_PA,
                    -> return true
                    else -> Unit
                }
            }
            i += Character.charCount(cp)
        }
        return false
    }
}
