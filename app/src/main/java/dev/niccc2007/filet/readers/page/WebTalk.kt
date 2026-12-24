package dev.niccc2007.filet.readers.page

import androidx.compose.ui.graphics.Color
import dev.niccc2007.filet.readers.DocEngines
import dev.niccc2007.filet.readers.engine.BookDress
import dev.niccc2007.filet.readers.engine.DocInk
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocPaper
import dev.niccc2007.filet.readers.engine.DocStart
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * The built-in engine's own language: which page a start opens and what it is handed, and what an
 * order is called there. Pure, and the only place in the app that knows any of it.
 */
object WebTalk {

    /** One call of the page's own `filet` object. */
    class Call(val name: String, vararg val args: Any?)

    // which html for which mess
    fun page(start: DocStart): String = when (start) {
        is DocStart.Word -> "filet-word.html"
        is DocStart.Slides -> "filet-slides.html"
        is DocStart.Sheet -> "filet-sheet.html"
        is DocStart.Book -> "filet-book.html"
        is DocStart.Pdf -> "filet-pdf.html"
    }

    /** The page a document of this [kind] will open in, or null for one that needs none. */
    fun page(kind: DocEngines.Draw): String? = when (kind) {
        DocEngines.Draw.WORD -> "filet-word.html"
        DocEngines.Draw.SLIDES -> "filet-slides.html"
        DocEngines.Draw.SHEET -> "filet-sheet.html"
        DocEngines.Draw.BOOK -> "filet-book.html"
        DocEngines.Draw.PLAIN -> null
    }

    fun options(start: DocStart): JSONObject = when (start) {
        is DocStart.Word -> JSONObject().put("ground", start.ground.css()).put("maths", start.maths).put("worker", true)
            .put("password", start.password).put("first", start.first?.let { Base64.getEncoder().encodeToString(it) }).paper(start.paper)
        is DocStart.Slides -> JSONObject().put("password", start.password).put("slide", start.slide).put("bare", start.bare).put("still", start.still)
            .put("colours", start.colours.run { colours("ground" to ground, "well" to well, "ink" to ink, "quiet" to quiet, "accent" to accent) })
            .put("words", JSONObject().put("notes", start.notes).put("slide", start.each)).paper(start.paper)
        is DocStart.Sheet -> JSONObject().put("password", start.password).put("plain", start.table).put("still", start.still).put("whole", start.whole)
            .put("first", start.first?.let { Base64.getEncoder().encodeToString(it) })
            .put("colours", start.colours.run { colours("paper" to paper, "head" to head, "line" to line, "quiet" to quiet, "chosen" to chosen, "accent" to accent, "ink" to ink, "raised" to raised) })
            .also { o -> start.at?.let { o.put("part", it.part).put("item", it.item).put("column", it.column).put("within", it.within.toDouble()).put("mark", it.mark) } }
        is DocStart.Pdf -> JSONObject().put("password", start.password)
        is DocStart.Book -> JSONObject()
            // It tells a comic from a book of the same bytes by its name, and needs no more of it.
            .put("name", "book" + start.ending).put("look", dress(start.dress)).put("mark", start.mark)
            .put("words", JSONObject().put("onward", start.onward)).put("sheets", start.sheets)
    }

    // turning orders into javascript. forgive me
    fun call(order: DocOrder): Call = when (order) {
        is DocOrder.To -> Call("go", order.item, order.within.toDouble())
        is DocOrder.ToShare -> Call("share", order.share)
        is DocOrder.ToMark -> Call("go", order.mark)
        is DocOrder.Find -> Call("find", order.words, order.from)
        DocOrder.Next -> Call("next")
        DocOrder.Previous -> Call("previous")
        is DocOrder.Headings -> Call("headings", JSONArray(order.titles))
        is DocOrder.Full -> Call("full", order.on)
        is DocOrder.Over -> Call("over", order.on)
        is DocOrder.Tab -> Call("tab", order.part)
        is DocOrder.Size -> Call("size", order.zoom.toDouble(), order.done)
        is DocOrder.Columns -> Call("columns", order.share.toDouble())
        is DocOrder.Rows -> Call("rows", order.share.toDouble())
        is DocOrder.AsExcel -> Call("excel", order.on)
        is DocOrder.Visit -> Call("visit", order.part, order.row, order.column, order.mark)
        DocOrder.Clear -> Call("clear")
        is DocOrder.Under -> Call("under", order.dp)
        is DocOrder.Turn -> Call("turn", order.way, order.id)
        is DocOrder.Dress -> Call("look", dress(order.dress).put("live", order.live))
        is DocOrder.Tap -> Call("tap", order.x.toDouble(), order.y.toDouble())
        is DocOrder.Peek -> Call("peek", order.share)
        is DocOrder.Zoom -> Call("zoom", order.scale.toDouble(), order.x.toDouble(), order.y.toDouble())
        is DocOrder.Hold -> Call("hold", order.x.toDouble(), order.y.toDouble(), order.page)
        is DocOrder.Reach -> Call("reach", order.end, order.x.toDouble(), order.y.toDouble(), order.done, order.page)
        is DocOrder.Onward -> Call("onward", order.way)
        is DocOrder.Ribbons -> Call("ribbons", JSONArray(order.spots))
        is DocOrder.Marks -> Call("marks", JSONArray(order.all.map(::ink)))
        is DocOrder.See -> Call("see", order.id)
        is DocOrder.Sheet -> Call("sheet", order.number)
        is DocOrder.Paper -> Call("paper", order.name)
        is DocOrder.Pictures -> Call("pictures", order.page)
        DocOrder.PickAll -> Call("all")
        DocOrder.Unpick -> Call("unpick")
    }

    private fun JSONObject.paper(p: DocPaper?): JSONObject = if (p == null) this else put("paper", p.ground.css()).put("ink", p.ink.css()).put("dark", p.dark)

    private fun ink(m: DocInk): JSONObject = JSONObject()
        .put("id", m.id).put("words", m.words).put("before", m.before).put("after", m.after).put("item", m.item).put("spot", m.spot)
        .put("fill", (if (m.dark) m.onDark else m.onLight).css()).put("inks", JSONArray(listOf(m.onLight.css(), m.onDark.css())))
        .put("line", m.under).put("note", m.note).put("dot", m.dot.css()).put("file", m.inFile)

    private fun dress(d: BookDress): JSONObject = JSONObject()
        .put("size", d.size).put("font", d.font).put("line", d.line).put("margin", d.margin)
        .put("paper", d.paper.css()).put("ink", d.ink.css()).put("link", d.link.css())
        .put("even", d.even).put("edges", d.edges).put("turning", d.turning).put("pages", d.pages).put("top", d.top).put("bottom", 0)

    private fun colours(vararg of: Pair<String, Color?>): JSONObject = JSONObject().also { o -> of.forEach { (name, c) -> if (c != null) o.put(name, c.css()) } }
}
