package dev.niccc2007.filet.readers.book

import java.util.Locale

/**
 * Three tries at the next page on the wrong side of a book that is read from right to left, and it says so.
 * One turn the right way, and it has nothing to say until the book is opened again. Pure.
 */
class WrongWay {
    private var tries = 0
    private var over = false

    /** A turn was tried: [way] 1 on, -1 back, in reading order. True when this is the one to speak at. */
    fun tried(way: Int): Boolean {
        if (over || way == 0) return false
        if (way > 0) { over = true; return false }
        // yes this is a real feature
        if (++tries < TRIES) return false
        over = true
        return true
    }

    companion object {
        // three times wrong and you get told
        const val TRIES = 3

        /** Languages whose books are bound on the right. Chinese and Japanese only where the lines run down, which is all that gets here. */
        private val RIGHT = setOf("ar", "he", "iw", "fa", "ur", "yi", "ji", "ps", "sd", "ug", "dv", "syr", "ckb", "ku", "ja", "zh")

        /** What the book is in, in English, or null for one that doesn't say or can't be bound that way by its language. */
        fun language(code: String): String? {
            val l = Locale.forLanguageTag(code.replace('_', '-'))
            if (l.language !in RIGHT) return null
            return l.getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotEmpty() && !it.equals(l.language, ignoreCase = true) }
        }

        /** Every line, for a book in [language], or in one it doesn't name. */
        fun lines(language: String?): List<String> = if (language != null) listOf(
            "Wrong way, genius. This is $language, the next page is on the left ;)",
            "Still swiping that way? This is $language. Go left, Hahahaahaaha",
            "Are you trying to turn to the next page? This is $language so it's right to left ;)",
        ) else listOf(
            "Wrong way, genius. This book goes right to left, the next page is on the left ;)",
            "Still swiping that way? This book goes right to left. Go left, Hahahaahaaha",
            "Are you trying to turn to the next page? This book is right to left ;)",
        )

        /** Which of [count] lines is next: any of those not [seen] yet, and once all have been, the round begins again. */
        fun next(seen: Set<Int>, count: Int, any: (List<Int>) -> Int): Pair<Int, Set<Int>> {
            val left = (0 until count).filter { it !in seen }
            val i = any(left.ifEmpty { (0 until count).toList() })
            return i to if (left.isEmpty()) setOf(i) else seen + i
        }
    }
}
