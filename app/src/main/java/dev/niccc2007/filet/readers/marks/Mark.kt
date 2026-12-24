package dev.niccc2007.filet.readers.marks

import org.json.JSONArray
import org.json.JSONObject

/** The five colours. What each looks like on a paper is `MarkInk`'s. */
enum class Hue(val tag: String, val label: String) {
    YELLOW("y", "Yellow"), GREEN("g", "Green"), BLUE("b", "Blue"), PINK("p", "Pink"), ORANGE("o", "Orange"),
    ;

    companion object {
        fun of(tag: String?): Hue = entries.firstOrNull { it.tag == tag } ?: YELLOW
    }
}

/**
 * One highlight, kept by its words and not by where they stood.
 *
 * Decision: the words, with the letters on either side of them, are the address. The same document is
 * drawn as pages, as plain text and as the file's own XML, and no number means the same in all three:
 * a page moves with the paper, a paragraph count differs between the engine and the file. Words are in
 * all of them. [MarkFind] finds them again, and works after the file was edited elsewhere too.
 *
 * @param words what is marked, as it was read.
 * @param before the letters just before it, and [after] the ones that follow, to tell two of the same
 *   words apart. See [MarkFind.contextOf].
 * @param item the page, slide or chapter it was made on, from 0, or -1 where there are no pages to tell: Word's Reading view. A hint for a list, and for a tie.
 * @param share how far into the document it is, from 0 to 1, for the same.
 * @param spot the engine's own address for it, where it has one: a book's, or a PDF's lines on its pages.
 * @param under a line under the words instead of colour behind them.
 */
data class Mark(
    val id: String,
    val words: String,
    val before: String = "",
    val after: String = "",
    val item: Int = 0,
    val share: Float = 0f,
    val spot: String = "",
    val hue: Hue = Hue.YELLOW,
    val under: Boolean = false,
    val note: String = "",
    val at: Long = 0L,
    /** The chapter it is in, where the document says. */
    val label: String = "",
    /** What counted [item], where pages can be counted in more ways than one: a book's sheets. */
    val by: String = "",
) {
    /** The same words at the same place, whatever they are marked with. */
    fun sameWords(o: Mark): Boolean =
        MarkFind.plain(words) == MarkFind.plain(o.words) && before == o.before && after == o.after

    fun json(): JSONObject = JSONObject()
        .put("id", id).put("w", words).put("b", before).put("a", after).put("i", item).put("s", share.toDouble())
        .put("p", spot).put("h", hue.tag).put("u", under).put("n", note).put("t", at).put("l", label).put("c", by)

    companion object {
        /** The most a highlight holds. Longer is a chapter, and the page's own answer is cut there too. */
        const val MOST_WORDS = 20_000
        const val MOST_NOTE = 4_000
        const val MOST_SPOT = 60_000

        fun read(o: JSONObject): Mark? {
            val words = o.optString("w").take(MOST_WORDS)
            if (MarkFind.plain(words).isEmpty()) return null
            return Mark(
                id = o.optString("id").take(80).ifEmpty { return null },
                words = words, before = o.optString("b").take(MarkFind.CONTEXT), after = o.optString("a").take(MarkFind.CONTEXT),
                item = o.optInt("i").coerceAtLeast(-1),
                share = o.optDouble("s", 0.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f,
                spot = o.optString("p").takeIf { it.length <= MOST_SPOT }.orEmpty(), hue = Hue.of(o.optString("h")), under = o.optBoolean("u"),
                note = o.optString("n").take(MOST_NOTE), at = o.optLong("t"), label = o.optString("l").take(200), by = o.optString("c").take(80),
            )
        }
    }
}

/**
 * Everything kept for one file: the highlights the file doesn't have yet, the ones it has that were
 * taken off here, and the pages bookmarked.
 *
 * A Word file, a deck and a PDF can hold highlights of their own ([shown] puts those and ours
 * together), so ours are only what Save has still to put in. A book can't, and keeps them all here.
 */
data class MarkBook(
    val mine: List<Mark> = emptyList(),
    /** Highlights in the file that were removed, or changed, which is one removed and one of ours. */
    val gone: List<Mark> = emptyList(),
    val pages: List<PageMark> = emptyList(),
    /** A book's pages on sheets of one size, a line for each way it was laid out, newest last. */
    val sheets: String = "",
) {
    val empty: Boolean get() = mine.isEmpty() && gone.isEmpty() && pages.isEmpty() && sheets.isEmpty()

    /** Whether Save has anything to do. */
    val unsaved: Boolean get() = mine.isNotEmpty() || gone.isNotEmpty()

    /** What is on the pages: the file's own that weren't taken off, and ours. */
    fun shown(inFile: List<Mark>): List<Mark> = inFile.filter { f -> gone.none { it.sameWords(f) } } + mine

    /** [m] added or changed, in place of [over]: the ones it lies on. */
    fun with(m: Mark, over: Collection<String>, inFile: List<Mark>): MarkBook {
        val cleared = over.fold(this) { b, id -> if (id == m.id) b else b.without(id, inFile) }
        val was = inFile.firstOrNull { it.id == m.id }
        return if (was == null) cleared.copy(mine = cleared.mine.filterNot { it.id == m.id } + m)
        // One of the file's own, changed: the file's goes and ours stands where it was.
        else cleared.copy(mine = cleared.mine.filterNot { it.sameWords(m) } + m.copy(id = MARK_OURS + was.id), gone = cleared.gone.filterNot { it.sameWords(was) } + was)
    }

    fun without(id: String, inFile: List<Mark>): MarkBook {
        val file = inFile.firstOrNull { it.id == id }
        return copy(
            mine = mine.filterNot { it.id == id },
            gone = if (file != null && gone.none { it.sameWords(file) }) gone + file else gone,
        )
    }

    fun paged(p: PageMark): MarkBook = copy(pages = if (pages.any { it.same(p) }) pages.filterNot { it.same(p) } else pages + p)

    /** With one more counting of its sheets: upright and sideways are two, and a change of the look another. */
    fun counted(counts: String): MarkBook {
        val key = counts.substringBefore(':')
        return copy(sheets = (sheets.split('|').filter { it.isNotEmpty() && it.substringBefore(':') != key } + counts).takeLast(4).joinToString("|"))
    }

    /** After Save put them in the file: only the bookmarks are left to keep here. */
    fun saved(): MarkBook = copy(mine = emptyList(), gone = emptyList())

    fun write(): String = JSONObject()
        .put("mine", JSONArray(mine.map { it.json() })).put("gone", JSONArray(gone.map { it.json() }))
        .put("pages", JSONArray(pages.map { it.json() })).put("sheets", sheets).toString()

    companion object {
        private const val MARK_OURS = "m:"

        fun read(raw: String?): MarkBook {
            val o = runCatching { JSONObject(raw.orEmpty()) }.getOrNull() ?: return MarkBook()
            fun <T : Any> list(name: String, one: (JSONObject) -> T?): List<T> =
                o.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(one) } }.orEmpty()
            return MarkBook(list("mine", Mark::read), list("gone", Mark::read), list("pages", PageMark::read), o.optString("sheets"))
        }
    }
}

/** A bookmarked page. [spot] is a book's own address for it, which holds when the page numbers change. */
data class PageMark(val item: Int, val spot: String = "", val label: String = "", val share: Float = 0f, val at: Long = 0L, val by: String = "") {
    fun same(o: PageMark): Boolean = if (spot.isEmpty() && o.spot.isEmpty()) item == o.item else spot == o.spot

    fun json(): JSONObject = JSONObject().put("i", item).put("p", spot).put("l", label).put("s", share.toDouble()).put("t", at).put("c", by)

    companion object {
        fun read(o: JSONObject): PageMark = PageMark(
            o.optInt("i").coerceAtLeast(0), o.optString("p").take(2_000), o.optString("l").take(200),
            o.optDouble("s", 0.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f, o.optLong("t"), o.optString("c").take(80),
        )
    }
}
