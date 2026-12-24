package dev.niccc2007.filet.readers.page

import dev.niccc2007.filet.readers.engine.DocMarking
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.marks.Mark
import dev.niccc2007.filet.readers.marks.MarkFind
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * The page's reports, read. Pure.
 *
 * The danger: a report is written by our own script, but out of what a stranger's
 * file says - its page count, its headings, the address behind its link. So every value is read as
 * if the file had written it: a known name, a number inside its range, words cut to a length and
 * freed of control characters. One wrong field drops the whole report ([read] answers null).
 */
object ReaderMail {
    const val MOST_PAGES = 1_000_000
    const val MOST_ENTRIES = 2_000
    private const val HOUR_MS = 3_600_000
    private const val LABEL = 200
    private const val MOST_HELD = 20
    private const val MARK = 2_000
    private const val TEXT = 4_000

    /** The report [json] is, or null for anything that is not exactly one of them. */
    fun read(json: String): DocReport? = runCatching {
        val t = JSONTokener(json)
        val o = t.nextValue() as? JSONObject ?: return null
        if (t.nextClean() != '\u0000') return null
        when (o.opt("is")) {
            "shown" -> DocReport.Shown(o.int("pages", 0, MOST_PAGES))
            "count" -> DocReport.Count(o.int("pages", 0, MOST_PAGES), o.flag("all"))
            "place" -> DocReport.Place(
                o.int("item", 0, MOST_PAGES * 2), o.share("within"), o.int("part", 0, 10_000), o.int("column", 0, 20_000),
                o.share("whole"), o.words("label", LABEL), o.exact("mark", MARK), o.flag("top"), o.flag("end"), o.words("sheet", 20),
                far = o.share("far"), held = o.exacts("held", MOST_HELD),
            )
            "marked" -> DocReport.Marked(o.exact("id", 80), o.share("left"), o.share("top"), o.share("right"), o.share("bottom")).takeIf { it.id.isNotEmpty() }
            "sheets" -> DocReport.Sheets(o.exact("counts", 40_000)).takeIf { SHEETS.matches(it.counts) }
            "contents" -> {
                val a = o.opt("entries") as? JSONArray ?: return null
                if (a.length() > MOST_ENTRIES) return null
                DocReport.Contents((0 until a.length()).map { i -> (a.opt(i) as? JSONObject ?: return null).let { DocReport.Entry(it.words("title", LABEL), it.int("depth", 0, 12), it.exact("mark", MARK), it.share("at")) } }, o.flag("more"))
            }
            "book" -> DocReport.Book(o.words("title", LABEL), o.words("by", LABEL), o.flag("fixed"), o.flag("backwards"), o.flag("single"), if (o.has("language")) o.words("language", 35) else "", o.flag("printed"))
            "turned" -> DocReport.Turned(o.int("id", 0, Int.MAX_VALUE))
            "jumped" -> DocReport.Jumped(o.exact("mark", MARK))
            "peek" -> DocReport.Peek(o.words("text", 240))
            "found" -> DocReport.Found(o.int("count", 0, MOST_PAGES), o.int("at", 0, MOST_PAGES), o.flag("more")).takeIf { it.at <= it.count }
            "link" -> DocReport.Link(o.exact("address", MARK)).takeIf { opens(it.address) }
            "ask" -> DocReport.Ask
            "took" -> DocReport.Took(o.step("ready"), o.step("read"), o.step("parsed"), o.step("shown"), o.step("drawn"), o.step("all"))
            "pan" -> DocReport.Pan(o.int("ms", 0, HOUR_MS), o.int("frames", 0, MOST_PAGES), o.int("missed", 0, MOST_PAGES), o.int("worst", 0, HOUR_MS))
            "stopped" -> DocReport.Stopped(o.int("ms", 0, HOUR_MS), o.int("at", 0, HOUR_MS), DocReport.Stopped.Work.entries.firstOrNull { it.name.lowercase() == o.opt("doing") } ?: return null)
            "picked" -> if (o.opt("kind") == "none") DocReport.Unpicked else picked(o)
            "spots" -> spots(o)
            "pictures" -> DocReport.Pictures(o.int("page", 0, MOST_PAGES), boxes(o.opt("rects") as? JSONArray) ?: return null)
            "tap" -> DocReport.Tap(o.share("x"), o.share("y"))
            "cell" -> DocReport.Cell(
                o.int("part", 0, 10_000), o.int("row", 0, MOST_PAGES * 2), o.int("column", 0, 20_000),
                o.words("text", TEXT), o.words("kind", 20), o.words("formula", TEXT), o.words("stored", TEXT),
            )
            "failed" -> DocReport.Failed(DocReport.Why.entries.firstOrNull { it.name.lowercase() == o.opt("why") } ?: return null, o.words("detail", LABEL), o.flag("whole"))
            else -> null
        }
    }.getOrNull()

    private fun picked(o: JSONObject): DocReport.Picked? {
        val kind = DocReport.Picked.Kind.entries.firstOrNull { it.name.lowercase() == o.opt("kind") } ?: return null
        fun end(n: String) = if (o.flag(n)) DocReport.Picked.End(o.share(n + "x"), o.share(n + "y"), o.share(n + "h")) else null
        fun cell(n: String, most: Int) = o.int(n, 0, most)
        return DocReport.Picked(
            kind, end("a"), end("b"), o.share("left"), o.share("top"), o.share("right"), o.share("bottom"), o.flag("swapped"), o.flag("back"), o.flag("moving"),
            DocReport.Picked.Cells(cell("r0", MOST_PAGES * 2), cell("c0", 20_000), cell("r1", MOST_PAGES * 2), cell("c1", 20_000)),
        )
    }

    private fun numbers(a: Any?, size: Int): FloatArray? {
        if (a == null) return null
        if (a !is JSONArray || a.length() != size) throw Bad()
        return FloatArray(size) { i ->
            val d = (a.opt(i) as? Number)?.toDouble() ?: throw Bad()
            if (d.isNaN() || d < 0.0 || d > if (i == 0) MOST_PAGES.toDouble() else 1.0) throw Bad()
            d.toFloat()
        }
    }

    private fun boxes(a: JSONArray?): List<DocReport.Spots.Box>? {
        if (a != null && a.length() > MOST_BOXES) return null
        return (0 until (a?.length() ?: 0)).map { i -> numbers(a!!.opt(i) ?: throw Bad(), 5)!!.let { DocReport.Spots.Box(it[0].toInt(), it[1], it[2], it[3], it[4]) } }
    }

    private fun spots(o: JSONObject): DocReport? {
        val what = o.opt("what")
        if (what == "none") return DocReport.Wordless(o.int("page", 0, MOST_PAGES), read = !o.flag("unread"), scan = o.flag("scan"))
        if (what != "pick" && what != "find") return null
        val all = boxes(o.opt("rects") as? JSONArray) ?: return null
        fun spot(name: String) = numbers(o.opt(name), 4)?.let { DocReport.Spots.Spot(it[0].toInt(), it[1], it[2], it[3]) }
        return DocReport.Spots(
            what == "find",
            all,
            spot("a"), spot("b"), o.flag("swapped"), o.flag("back"),
        )
    }

    // 1000 boxes max. it's a selection not a painting
    private const val MOST_BOXES = 1_000

    /** What is selected, as it came out of the page: any text, but text only, and no more than [MOST_PICKED] of it. */
    fun text(answer: String?): String = runCatching { JSONTokener(answer ?: "").nextValue() as? String }.getOrNull().orEmpty().replace("\u0000", "").take(MOST_PICKED)

    /** What a selection would be as a highlight, or null for nothing, or for anything that isn't exactly one. */
    fun marking(answer: String?): DocMarking? = runCatching {
        val o = JSONTokener(answer ?: "").nextValue() as? JSONObject ?: return null
        fun string(name: String, most: Int) = (o.opt(name) as? String).orEmpty().filterNot { it.isISOControl() && it != '\n' && it != '\t' }.take(most)
        val over = (o.opt("over") as? JSONArray)?.let { a -> (0 until minOf(a.length(), 200)).mapNotNull { (a.opt(it) as? String)?.take(80) } }.orEmpty()
        // A PDF's lines or a book's address: whole or not at all, since half of one leads somewhere else.
        val spot = string("spot", Mark.MOST_SPOT + 1).takeIf { it.length <= Mark.MOST_SPOT }.orEmpty()
        DocMarking(string("words", Mark.MOST_WORDS), string("before", MarkFind.CONTEXT), string("after", MarkFind.CONTEXT), o.int("item", 0, MOST_PAGES * 2), o.share("share"), spot, o.words("label", LABEL), over)
            .takeIf { MarkFind.plain(it.words).isNotEmpty() }
    }.getOrNull()

    private val SHEETS = Regex("""[\w. ]{1,80}:\d{1,6}(,\d{1,6}){0,5000}""")

    /** The clipboard goes through a channel that takes a megabyte for all of Android: the page hands over no more than this either. */
    const val MOST_PICKED = 300_000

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

    /** A time in the opening, or -1 for one not reached. */
    private fun JSONObject.step(name: String): Int = if (has(name)) int(name, 0, HOUR_MS) else -1

    private fun JSONObject.share(name: String): Float {
        if (!has(name)) return 0f
        val d = (opt(name) as? Number)?.toDouble() ?: throw Bad()
        if (d.isNaN() || d < 0.0 || d > 1.0) throw Bad()
        return d.toFloat()
    }

    private fun JSONObject.exacts(name: String, most: Int): List<String> {
        val a = opt(name) ?: return emptyList()
        if (a !is JSONArray || a.length() > most) throw Bad()
        return (0 until a.length()).map { i -> (a.opt(i) as? String)?.takeIf { it.length <= MARK } ?: throw Bad() }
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

/**
 * How many reports are taken: [perSecond] of them and [charsPerSecond] letters, over a sliding
 * second. A page that goes wrong, or is made to, is then not heard, rather than flooding the app.
 */
class MailLimit(private val perSecond: Int = 60, private val charsPerSecond: Int = 256 * 1024) {
    private val taken = ArrayDeque<Pair<Long, Int>>()
    private var chars = 0

    @Synchronized
    fun take(length: Int, nowMs: Long): Boolean {
        // the page talks too much. count the words
        while (taken.isNotEmpty() && nowMs - taken.first().first >= 1_000) chars -= taken.removeFirst().second
        if (taken.size >= perSecond || chars + length > charsPerSecond) return false
        taken.addLast(nowMs to length)
        chars += length
        return true
    }
}
