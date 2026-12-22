package dev.niccc2007.filet.readers.page

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * What the page may tell the app, and nothing else. Pure.
 *
 * The danger: a report is written by our own script, but out of what a stranger's
 * file says - its page count, its headings, the address behind its link. So every value is read as
 * if the file had written it: a known name, a number inside its range, words cut to a length and
 * freed of control characters. One wrong field drops the whole report ([read] answers null).
 */
sealed interface ReaderMail {

    /** Something can be seen. [pages] is how many there are so far, 0 where the word means nothing. */
    data class Shown(val pages: Int) : ReaderMail

    /** Laid out: [pages], and [all] once that is the final number. */
    data class Count(val pages: Int, val all: Boolean) : ReaderMail

    /**
     * Where the reader is: page, slide, row or chapter [item], [within] of the way into it, on sheet
     * [part] at [column]. [mark] finds it again (a book's own address for a spot), [label] names it.
     */
    data class Place(
        val item: Int, val within: Float, val part: Int, val column: Int, val whole: Float,
        val label: String, val mark: String, val top: Boolean, val end: Boolean,
    ) : ReaderMail

    /** Headings, sheets or slides, in order. [more] when they follow on from the ones before. */
    data class Contents(val entries: List<Entry>, val more: Boolean) : ReaderMail

    /** [at] is how far into the whole document it is, for the marks on a seek bar. */
    data class Entry(val title: String, val depth: Int, val mark: String, val at: Float)

    /** What a book says of itself. [fixed]: its pages are pictures, zoomed and not resized. [backwards]: read from right to left. [single]: never two pages side by side. */
    data class Book(val title: String, val by: String, val fixed: Boolean, val backwards: Boolean, val single: Boolean = false) : ReaderMail

    /** The turn asked for as [id] is on the screen. */
    data class Turned(val id: Int) : ReaderMail

    /** The words at a place on a book's seek bar. */
    data class Peek(val text: String) : ReaderMail

    /** A link inside the document was followed; [mark] is the place it was followed from. */
    data class Jumped(val mark: String) : ReaderMail

    /** [at] is the match being shown, from 1, or 0 with none. [more] while still looking. */
    data class Found(val count: Int, val at: Int, val more: Boolean) : ReaderMail

    /** A tap on a link out of the document. Only ever offered to the reader, never followed. */
    data class Link(val address: String) : ReaderMail

    /** A tap on the page itself, as shares of its width and height. */
    data class Tap(val x: Float, val y: Float) : ReaderMail

    /** The page asks for the app's part: which slide to go to, or a sheet's size controls as it is pinched. */
    data object Ask : ReaderMail

    /** A cell that was tapped. */
    data class Cell(val part: Int, val row: Int, val column: Int, val text: String, val kind: String, val formula: String, val stored: String) : ReaderMail

    /**
     * Something can't be drawn, and in which of the ways the app has words for. [whole]: it is the
     * document, even if some of it is on screen already, and not one page or picture in it.
     */
    data class Failed(val why: Why, val detail: String, val whole: Boolean = false) : ReaderMail

    enum class Why { PASSWORD, WRONG_PASSWORD, PROTECTED, DAMAGED, TOO_OLD, ENGINE }

    companion object {
        const val MOST_PAGES = 1_000_000
        const val MOST_ENTRIES = 2_000
        private const val LABEL = 200
        private const val MARK = 2_000
        private const val TEXT = 4_000

        /** The report [json] is, or null for anything that is not exactly one of the above. */
        fun read(json: String): ReaderMail? = runCatching {
            val t = JSONTokener(json)
            val o = t.nextValue() as? JSONObject ?: return null
            if (t.nextClean() != '\u0000') return null
            when (o.opt("is")) {
                "shown" -> Shown(o.int("pages", 0, MOST_PAGES))
                "count" -> Count(o.int("pages", 0, MOST_PAGES), o.flag("all"))
                "place" -> Place(
                    o.int("item", 0, MOST_PAGES * 2), o.share("within"), o.int("part", 0, 10_000), o.int("column", 0, 20_000),
                    o.share("whole"), o.words("label", LABEL), o.exact("mark", MARK), o.flag("top"), o.flag("end"),
                )
                "contents" -> {
                    val a = o.opt("entries") as? JSONArray ?: return null
                    if (a.length() > MOST_ENTRIES) return null
                    Contents((0 until a.length()).map { i -> (a.opt(i) as? JSONObject ?: return null).let { Entry(it.words("title", LABEL), it.int("depth", 0, 12), it.exact("mark", MARK), it.share("at")) } }, o.flag("more"))
                }
                "book" -> Book(o.words("title", LABEL), o.words("by", LABEL), o.flag("fixed"), o.flag("backwards"), o.flag("single"))
                "turned" -> Turned(o.int("id", 0, Int.MAX_VALUE))
                "jumped" -> Jumped(o.exact("mark", MARK))
                "peek" -> Peek(o.words("text", 240))
                "found" -> Found(o.int("count", 0, MOST_PAGES), o.int("at", 0, MOST_PAGES), o.flag("more")).takeIf { it.at <= it.count }
                "link" -> Link(o.exact("address", MARK)).takeIf { opens(it.address) }
                "ask" -> Ask
                "tap" -> Tap(o.share("x"), o.share("y"))
                "cell" -> Cell(
                    o.int("part", 0, 10_000), o.int("row", 0, MOST_PAGES * 2), o.int("column", 0, 20_000),
                    o.words("text", TEXT), o.words("kind", 20), o.words("formula", TEXT), o.words("stored", TEXT),
                )
                "failed" -> Failed(Why.entries.firstOrNull { it.name.lowercase() == o.opt("why") } ?: return null, o.words("detail", LABEL), o.flag("whole"))
                else -> null
            }
        }.getOrNull()

        /** The only kinds of address a document may offer to open. */
        fun opens(address: String): Boolean =
            address.substringBefore(':', "").lowercase() in setOf("http", "https", "mailto", "tel") && address.none { it.isISOControl() || it.isWhitespace() }

        private class Bad : Exception()

        private fun JSONObject.int(name: String, least: Int, most: Int): Int {
            if (!has(name)) return least
            val n = opt(name) as? Number ?: throw Bad()
            val d = n.toDouble()
            if (d.isNaN() || d != Math.rint(d) || d < least || d > most) throw Bad()
            return d.toInt()
        }

        private fun JSONObject.share(name: String): Float {
            if (!has(name)) return 0f
            val d = (opt(name) as? Number)?.toDouble() ?: throw Bad()
            if (d.isNaN() || d < 0.0 || d > 1.0) throw Bad()
            return d.toFloat()
        }

        private fun JSONObject.flag(name: String): Boolean = if (!has(name)) false else opt(name) as? Boolean ?: throw Bad()

        /** Words to show: cut to length, on one line, with nothing that can reorder or hide what is beside them. */
        private fun JSONObject.words(name: String, most: Int): String {
            if (!has(name)) return ""
            val s = opt(name) as? String ?: throw Bad()
            return s.map { if (it.isWhitespace()) ' ' else it }.filterNot { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
                .joinToString("").replace(Regex(" +"), " ").trim().let { dev.niccc2007.filet.text.Clusters.take(it, most) }
        }

        /** A value handed back to the engine or opened: whole or not at all. */
        private fun JSONObject.exact(name: String, most: Int): String {
            if (!has(name)) return ""
            val s = opt(name) as? String ?: throw Bad()
            if (s.length > most || s.any { it.isISOControl() }) throw Bad()
            return s
        }
    }
}

/**
 * How many reports are taken: [perSecond] of them and [charsPerSecond] letters, over a sliding
 * second. A page that goes wrong, or is made to, is then not heard, rather than flooding the app.
 */
class MailLimit(private val perSecond: Int = 60, private val charsPerSecond: Int = 256 * 1024) {
    private val taken = ArrayDeque<Pair<Long, Int>>()
    private var chars = 0

    @Synchronized
    fun take(length: Int, nowMs: Long): Boolean {
        while (taken.isNotEmpty() && nowMs - taken.first().first >= 1_000) chars -= taken.removeFirst().second
        if (taken.size >= perSecond || chars + length > charsPerSecond) return false
        taken.addLast(nowMs to length)
        chars += length
        return true
    }
}
