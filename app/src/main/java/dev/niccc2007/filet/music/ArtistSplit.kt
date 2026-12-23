package dev.niccc2007.filet.music

/**
 * The acts an artist credit names, for the Artists shelf and for respelling a name inside a
 * longer credit.
 *
 * Decision: a credit is split for certain only where the tag says so in a way no act's own name
 * does: "feat." / "ft." / "featuring", and the separators of a tag holding several values (";",
 * " / " with spaces). "&", "," and " x " also join acts, but just as often belong to one:
 * Simon & Garfunkel, Tyler, The Creator, Crosby, Stills & Nash. Those split only when every name
 * they would make is an act with songs of its own here ([parts]' `known`), so a duo is kept whole
 * unless the library itself shows its members recording apart. Splitting them always would hang
 * Garfunkel's own card beside Simon's; never splitting them would leave "Drake & Future" a third
 * artist beside Drake and Future.
 */
object ArtistSplit {

    /** One act named in a credit, and where its name stands in the credit's text. */
    data class Part(val text: String, val start: Int, val end: Int)

    /**
     * The acts [credit] names, in order, each with its place in [credit]. [known] says whether a
     * name (as written) is an act with songs of its own; see [knownKeys].
     */
    fun parts(credit: String, known: (String) -> Boolean): List<Part> {
        val out = ArrayList<Part>()
        // feat. ft. featuring. shut up
        for (span in always(credit)) {
            val text = credit.substring(span.first, span.last + 1)
            val split = conditional(credit, span, ALL_JOINS, known) ?: conditional(credit, span, COMMA_ONLY, known)
            if (split != null) out += split else out += Part(text, span.first, span.last + 1)
        }
        return out
    }

    /** The names alone. */
    fun names(credit: String, known: (String) -> Boolean): List<String> = parts(credit, known).map { it.text }

    /**
     * The act [credit] is led by: what stands before its first certain cut. "Drake feat. Rihanna"
     * is Drake's song, so an untagged album of Drake's songs with one guest is still Drake's.
     */
    fun lead(credit: String): String =
        always(credit).firstOrNull()?.let { credit.substring(it.first, it.last + 1) } ?: credit.trim()

    /**
     * Every act with songs of its own among [credits] (each song's artist and album artist), as
     * [MusicNames.key]s: what is left of a credit once only the certain separators are cut. A
     * credit of "Simon & Garfunkel" makes the duo known, not Simon nor Garfunkel.
     */
    fun knownKeys(credits: Iterable<String?>): Set<String> {
        val keys = HashSet<String>()
        for (c in credits) {
            if (MusicNames.missing(c)) continue
            for (span in always(c!!)) keys += MusicNames.key(c.substring(span.first, span.last + 1))
        }
        keys -= ""
        return keys
    }

    /**
     * [credit] cut at the separators that always mean two acts, as trimmed spans. Only where a
     * name stands on both sides: "Little Feat" ends in the word, and is one act.
     */
    private fun always(credit: String): List<IntRange> {
        val spans = ArrayList<IntRange>()
        var from = 0
        for (m in ALWAYS.findAll(credit)) {
            val before = trimmed(credit, from, m.range.first)
            if (before.isEmpty() || trimmed(credit, m.range.last + 1, credit.length).isEmpty()) continue
            spans += before
            from = m.range.last + 1
        }
        spans += trimmed(credit, from, credit.length)
        return spans.filterNot { it.isEmpty() }
    }

    /**
     * [span] of [credit] cut at [joins], when every piece is a [known] act; null when it does not
     * split that way (fewer than two pieces, or one of them an act of no songs of its own).
     */
    private fun conditional(credit: String, span: IntRange, joins: Regex, known: (String) -> Boolean): List<Part>? {
        val text = credit.substring(span.first, span.last + 1)
        val pieces = ArrayList<IntRange>()
        var from = 0
        for (m in joins.findAll(text)) {
            pieces += trimmed(text, from, m.range.first)
            from = m.range.last + 1
        }
        pieces += trimmed(text, from, text.length)
        if (pieces.size < 2 || pieces.any { it.isEmpty() }) return null
        val parts = pieces.map { Part(text.substring(it.first, it.last + 1), span.first + it.first, span.first + it.last + 1) }
        return parts.takeIf { all -> all.all { known(it.text) } }
    }

    /**
     * [from] until [until] of [s] without the spaces at either end, and without a bracket left over
     * from "(feat. X)" or "[ft. X]": the closing one after the featured name.
     */
    private fun trimmed(s: String, from: Int, until: Int): IntRange {
        var a = from
        var b = until
        // trim both ends
        while (a < b && s[a].isWhitespace()) a++
        while (b > a && s[b - 1].isWhitespace()) b--
        val inner = s.substring(a, b)
        if (b > a && s[b - 1] == ')' && inner.count { it == ')' } > inner.count { it == '(' }) b--
        if (b > a && s[b - 1] == ']' && inner.count { it == ']' } > inner.count { it == '[' }) b--
        while (b > a && s[b - 1].isWhitespace()) b--
        return a until b
    }

    /** "feat." / "ft." / "featuring" (an opening bracket before it included), ";", and " / ". */
    private val ALWAYS = Regex("""\s*[(\[]?\b(?:feat|ft|featuring)\b\.?\s*|\s*;\s*|\s+/\s+""", RegexOption.IGNORE_CASE)

    /** "&", "," and " x " (also "×"). */
    private val ALL_JOINS = Regex("""\s*,\s*|\s*&\s*|\s+[x×]\s+""", RegexOption.IGNORE_CASE)

    /** "," alone, for "Jay, Simon & Garfunkel" where the duo is one act and Jay another. */
    private val COMMA_ONLY = Regex("""\s*,\s*""")
}
