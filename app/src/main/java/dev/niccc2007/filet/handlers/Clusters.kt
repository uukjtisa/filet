package dev.niccc2007.filet.handlers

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
 */
internal object Clusters {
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
}
