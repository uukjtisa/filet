package dev.niccc2007.filet.music

/**
 * When two spellings of an artist or an album name are the same name.
 *
 * Tags typed by many hands spell one act many ways: "Arctic Monkeys", "ARCTIC MONKEYS",
 * "arctic monkeys", "ChaseAtlantic" for "Chase Atlantic", "Simon and Garfunkel" for
 * "Simon & Garfunkel", "Beatles" for "The Beatles". [key] makes every one of those the same
 * text, and both the Music page's grouping and Clean up metadata compare by it, so the page and
 * the tool can never disagree about which names are one.
 *
 * Decision: case, spaces, punctuation, a leading "The", "&" against "and", and compatibility forms
 * (styled and full-width letters, which are one letter drawn another way), and nothing more.
 * Folding accents ("Beyoncé", "Beyonce") or spelling ("Colour", "Color") would merge names that
 * are only nearly the same, and a merge rewrites tags in files; a miss only leaves two cards.
 */
object MusicNames {

    /**
     * [name] reduced to what decides sameness: "The Arctic-Monkeys!" and "arctic monkeys" share one.
     *
     * Read as code points after NFKC, so the styled letters uploaders type for effect ("𝘊𝘩𝘢𝘴𝘦",
     * "𝙑𝙞𝙙𝙧𝙖𝙙𝙤", full-width "Ｃｈａｓｅ") are the plain letters they are drawn from.
     *
     * Bug identified here: the fold read UTF-16 units one at a time. A styled letter sits outside
     * the Basic Multilingual Plane as two surrogate units, neither of which is a letter, so every
     * one was dropped. Two different albums tagged in styled letters both folded to "", and two
     * songs of different artists in one folder became one untagged compilation, which Clean up then
     * offered as one album spelled two ways. A name with no letter or digit at all ("🔥", "!!!")
     * keeps its own symbols as its key, so it can't fold to the empty key either.
     */
    fun key(name: String): String {
        var s = plain(name).trim().lowercase()
        // A leading article only, and only when something follows it: "The The" keeps one "the".
        s = s.replace(LEADING_THE, "")
        s = s.replace("&", " and ")
        val out = StringBuilder(s.length)
        var i = 0
        // squash the name down until two match
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) out.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        if (out.isEmpty()) return s.filterNot { it.isWhitespace() }
        return out.toString()
    }

    /** [name] with compatibility forms (styled, full-width, ligatures) as the letters they stand for. */
    private fun plain(name: String): String = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC)

    /** Whether [name] is no name: blank, or the media index's stand-in for a missing tag. */
    fun missing(name: String?): Boolean = name.isNullOrBlank() || name.trim() == UNKNOWN

    /** The media index's text for a tag it did not find. */
    const val UNKNOWN = "<unknown>"

    /** What one spelling of a name is used by: how many files say it. */
    data class Spelling(val text: String, val files: Int)

    /**
     * The spelling to keep among [counts] (each spelling and how many files use it): the one most
     * files use. [Pick.Tie] when two or more share the top count, which is left to a person (or,
     * when switched on, to MusicBrainz) rather than settled by a rule that would be a guess.
     */
    fun pick(counts: Map<String, Int>): Pick {
        val ranked = counts.entries.filter { it.value > 0 }.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        if (ranked.isEmpty()) return Pick.None
        val top = ranked.first().value
        val leaders = ranked.filter { it.value == top }
        val all = ranked.map { Spelling(it.key, it.value) }
        return if (leaders.size == 1) Pick.Kept(leaders.first().key, all) else Pick.Tie(leaders.map { it.key }, all)
    }

    sealed interface Pick {
        data object None : Pick

        /** [text] is kept; [all] is every spelling with its count, most used first. */
        data class Kept(val text: String, val all: List<Spelling>) : Pick

        /** [leaders] share the top count; [all] is every spelling with its count. */
        data class Tie(val leaders: List<String>, val all: List<Spelling>) : Pick
    }

    /**
     * The spelling to show for a group of [names] (one per file) where no choice is being made:
     * the most used, and among equals the one with mixed case, so a page drawn before any clean-up
     * reads "Arctic Monkeys" rather than whichever spelling happened to sort first.
     */
    fun shown(names: Iterable<String>): String {
        val counts = names.groupingBy { it.trim() }.eachCount().filterKeys { it.isNotEmpty() }
        return counts.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }
                .thenByDescending { mixedCase(it.key) }
                .thenBy { it.key },
        ).firstOrNull()?.key.orEmpty()
    }

    /** Whether [s] has both upper- and lower-case letters: "Arctic Monkeys", not "ARCTIC MONKEYS". */
    fun mixedCase(s: String): Boolean = s.any { it.isUpperCase() } && s.any { it.isLowerCase() }

    /** For sorting by name: lower case, and a leading "The" not counted, as a record shop files it. */
    fun sortKey(name: String): String = plain(name).trim().lowercase().replace(LEADING_THE, "")

    // the the
    private val LEADING_THE = Regex("""^the\s+(?=\S)""")
}
