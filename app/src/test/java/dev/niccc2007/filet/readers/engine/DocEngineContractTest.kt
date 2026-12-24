package dev.niccc2007.filet.readers.engine

import android.content.Context
import android.view.View
import androidx.compose.ui.graphics.Color
import dev.niccc2007.filet.readers.DocEngines
import dev.niccc2007.filet.readers.DocEngines.Draw
import dev.niccc2007.filet.readers.Unshown
import dev.niccc2007.filet.readers.page.DocBytes
import dev.niccc2007.filet.readers.page.ReaderMail
import dev.niccc2007.filet.readers.page.ReaderState
import dev.niccc2007.filet.readers.page.WebEngine
import dev.niccc2007.filet.readers.page.WebTalk
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What every engine owes the screens, run against the built-in one and a made-up second one, so
 * nothing the screens rely on is quietly the built-in's own.
 *
 * The built-in is a web page, which no unit test can run. Everything of it that isn't the page is
 * here: the page it opens, what it hands over, each order by the name the page's script has for it,
 * and its reports as they arrive.
 */
class DocEngineContractTest {

    /** An engine under test: what it did with a start and an order, and a way to have it report. */
    private interface Rig {
        fun open(start: DocStart, tell: (DocReport) -> Unit)

        /** Whether it knew the order. */
        fun ask(order: DocOrder): Boolean
        fun report(report: DocReport)
    }

    private class Builtin : Rig {
        private var script = ""
        private lateinit var tell: (DocReport) -> Unit

        override fun open(start: DocStart, tell: (DocReport) -> Unit) {
            this.tell = tell
            val page = WebTalk.page(start)
            assertTrue(page, File(READERS, page).isFile)
            script = File(READERS, page.replace(".html", ".js")).readText().replace("\r\n", "\n").substringAfterLast("\n  return {")
            // It is handed over as part of a script: it has to be data and nothing else.
            org.json.JSONObject(WebTalk.options(start).toString())
        }

        override fun ask(order: DocOrder): Boolean = Regex("""(?<![\w.])${WebTalk.call(order).name}\b\s*[:(,]""").containsMatchIn(script)

        override fun report(report: DocReport) = ReaderMail.read(json(report))!!.let(tell)
    }

    private class Second : Rig {
        private lateinit var tell: (DocReport) -> Unit
        override fun open(start: DocStart, tell: (DocReport) -> Unit) { this.tell = tell }
        override fun ask(order: DocOrder): Boolean = true
        override fun report(report: DocReport) = tell(report)
    }

    private fun each(run: (Rig) -> Unit) = listOf(Builtin(), Second()).forEach(run)

    private val c = Color.White
    private val dress = BookDress(100, "own", 1.5, 22, c, c, c, even = true, edges = true, turning = "curl", top = 0)
    private val word = DocStart.Word(null, c, maths = true, first = byteArrayOf(1, 2))
    private val slides = DocStart.Slides(null, 0, bare = false, still = false, DocStart.Slides.Colours(c, c, c, c, c), "NOTES", "Slide")
    private val sheet = DocStart.Sheet("p", table = false, still = false, DocStart.Sheet.Colours(c, c, c, c, c, c), at = place)
    private val pdf = DocStart.Pdf("p")
    private val book = DocStart.Book(".cbz", dress, mark = "", onward = "Next chapter")
    private val pick = listOf(DocOrder.Hold(.1f, .2f), DocOrder.Reach(end = true, .3f, .4f, done = false), DocOrder.PickAll, DocOrder.Unpick)
    private val marks = listOf(DocOrder.Marks(listOf(DocInk("a", "words", "", "", 0, "", c, c, dark = false, under = false, note = true, dot = c, inFile = false))), DocOrder.See("a"))
    private val search = listOf(DocOrder.Find("a"), DocOrder.Next, DocOrder.Previous)

    private fun state() = ReaderState(DocBytes(0) { ByteArrayInputStream(ByteArray(0)) })

    @Test fun `every order a screen gives is known to the engine it is given to`() = each { rig ->
        val orders = mapOf(
            word to search + pick - DocOrder.Hold(.1f, .2f) + listOf(DocOrder.To(3), DocOrder.ToShare(.5), DocOrder.Headings(listOf("One"))) + marks,
            slides to search + pick + listOf(DocOrder.To(3), DocOrder.Full(true), DocOrder.Over(false)) + marks,
            sheet to search + pick + listOf(DocOrder.Tab(1), DocOrder.Size(1.2f, true), DocOrder.Columns(.1f), DocOrder.Rows(-.1f), DocOrder.AsExcel(true), DocOrder.Visit(0, 1, 2, ""), DocOrder.Clear, DocOrder.Under(132)),
            pdf to search + pick + DocOrder.Pictures(0),
            book to search + pick + listOf(DocOrder.Onward(1), DocOrder.ToShare(.5), DocOrder.ToMark("m"), DocOrder.Turn(1, 1), DocOrder.Dress(dress), DocOrder.Tap(.5f, .5f), DocOrder.Peek(.5), DocOrder.Zoom(2f, 0f, 0f), DocOrder.Sheet(4), DocOrder.Paper("57"), DocOrder.Ribbons(listOf("epubcfi(/6/4)"))) + marks,
        )
        for ((start, asked) in orders) {
            rig.open(start) { }
            for (o in asked) assertTrue("${rig.javaClass.simpleName}: ${o.javaClass.simpleName}", rig.ask(o))
        }
    }

    @Test fun `what it reports reaches the screen as it was said`() = each { rig ->
        val s = state()
        rig.open(word, s::take)
        rig.report(DocReport.Shown(2))
        rig.report(DocReport.Count(20, all = true))
        rig.report(place)
        assertTrue(s.shown)
        assertEquals(20, s.pages)
        assertTrue(s.counted)
        assertEquals(place, s.place)
        assertNull(s.failed)
    }

    @Test fun `a selection is there until it is let go of`() = each { rig ->
        val s = state()
        rig.open(sheet, s::take)
        val p = DocReport.Picked(DocReport.Picked.Kind.CELLS, null, null, .1f, .1f, .5f, .5f, swapped = false, back = false, moving = false, DocReport.Picked.Cells(1, 1, 2, 2))
        rig.report(p)
        assertEquals(p, s.picked)
        rig.report(p.copy(left = 0f, moving = true))
        assertEquals("where it was, while the page moves", p.copy(moving = true), s.picked)
        rig.report(DocReport.Unpicked)
        assertNull(s.picked)
    }

    @Test fun `a tapped highlight is there until the page moves or something is selected`() = each { rig ->
        val s = state()
        rig.open(word, s::take)
        rig.report(place)
        val m = DocReport.Marked("a", .1f, .2f, .3f, .4f)
        rig.report(m)
        assertEquals(m, s.marked)
        rig.report(place)
        assertEquals("the same place said again", m, s.marked)
        rig.report(place.copy(whole = .6f))
        assertNull(s.marked)
    }

    @Test fun `a document it fails on opens in the plain view, and a book says so`() = each { rig ->
        for (kind in Draw.entries - Draw.PLAIN) {
            for (why in listOf(DocReport.Why.DAMAGED, DocReport.Why.TOO_OLD, DocReport.Why.ENGINE)) {
                val s = state()
                rig.open(if (kind == Draw.BOOK) book else word, s::take)
                rig.report(DocReport.Failed(why, "", whole = true))
                assertEquals("$kind $why", if (kind == Draw.BOOK) Unshown.DAMAGED else Unshown.PLAIN, Unshown.of(s.failed, kind.plainly))
            }
        }
    }

    @Test fun `one that fails half way, dies or goes quiet ends the same way`() = each { rig ->
        val s = state()
        rig.open(word, s::take)
        rig.report(DocReport.Shown(1))
        rig.report(DocReport.Failed(DocReport.Why.ENGINE, "one page"))
        assertNull("one page of many", s.failed)
        rig.report(DocReport.Failed(DocReport.Why.ENGINE, "all of it", whole = true))
        assertEquals(Unshown.PLAIN, Unshown.of(s.failed, plain = true))
        assertEquals(Unshown.PLAIN, state().also { it.giveUp() }.let { Unshown.of(it.failed, plain = true) })
    }

    @Test fun `a locked one asks, and again after a wrong password`() = each { rig ->
        val s = state()
        rig.open(sheet, s::take)
        for (why in listOf(DocReport.Why.PASSWORD, DocReport.Why.WRONG_PASSWORD)) {
            rig.report(DocReport.Failed(why, ""))
            assertEquals(Unshown.ASK, Unshown.of(s.failed, plain = true))
            s.retry("p")
            assertNull(s.failed)
        }
    }

    // ---- who draws

    private class AddOn(private vararg val kinds: Draw) : DocEngine {
        override fun draws(kind: Draw) = kind in kinds
        override fun open(context: Context, document: DocBytes, start: DocStart, watch: Boolean, tell: (DocReport) -> Unit, gone: () -> Unit): DocPage = error("not opened here")
    }

    @Test fun `an add-on draws what it says it does and the built-in the rest`() {
        val addOn = AddOn(Draw.WORD, Draw.SLIDES)
        assertSame(addOn, DocEngines.choose(Draw.WORD, addOn, WebEngine))
        assertSame(WebEngine, DocEngines.choose(Draw.BOOK, addOn, WebEngine))
        for (kind in Draw.entries - Draw.PLAIN) {
            assertSame(WebEngine, DocEngines.choose(kind, null, WebEngine))
            assertTrue(WebEngine.draws(kind))
        }
        assertFalse(WebEngine.draws(Draw.PLAIN))
    }

    @Test fun `a folder is expected to open what it has most of`() {
        assertEquals(Draw.SHEET, DocEngines.likely(listOf("a.docx", "b.xlsx", "c.csv", "d.jpg", "e.jpg", "f.jpg")))
        assertEquals(Draw.BOOK, DocEngines.likely(listOf("a.epub")))
        assertNull(DocEngines.likely(listOf("a.jpg", "b.pdf", "c", ".docx.jpg")))
        assertNull(DocEngines.likely(emptyList()))
    }

    @Test fun `the page made ready for a kind is the page it opens in`() {
        for ((kind, start) in mapOf(Draw.WORD to word, Draw.SLIDES to slides, Draw.SHEET to sheet, Draw.BOOK to book)) assertEquals(WebTalk.page(start), WebTalk.page(kind))
        assertNull(WebTalk.page(Draw.PLAIN))
    }

    private companion object {
        val READERS = listOf("src/main/assets/readers", "app/src/main/assets/readers").map(::File).first { it.isDirectory }
        val place = DocReport.Place(3, .25f, 0, 0, .5f, "Three", "m", top = false, end = false)

        fun json(r: DocReport): String = org.json.JSONObject().apply {
            when (r) {
                is DocReport.Shown -> put("is", "shown").put("pages", r.pages)
                is DocReport.Count -> put("is", "count").put("pages", r.pages).put("all", r.all)
                is DocReport.Place -> put("is", "place").put("item", r.item).put("within", r.within.toDouble()).put("whole", r.whole.toDouble()).put("label", r.label).put("mark", r.mark)
                is DocReport.Picked -> put("is", "picked").put("kind", r.kind.name.lowercase()).put("left", r.left.toDouble()).put("top", r.top.toDouble()).put("right", r.right.toDouble()).put("bottom", r.bottom.toDouble()).put("moving", r.moving).put("r0", r.cells.top).put("c0", r.cells.left).put("r1", r.cells.bottom).put("c1", r.cells.right)
                is DocReport.Marked -> put("is", "marked").put("id", r.id).put("left", r.left.toDouble()).put("top", r.top.toDouble()).put("right", r.right.toDouble()).put("bottom", r.bottom.toDouble())
                is DocReport.Unpicked -> put("is", "picked").put("kind", "none")
                is DocReport.Failed -> put("is", "failed").put("why", r.why.name.lowercase()).put("detail", r.detail).put("whole", r.whole)
                else -> error("$r")
            }
        }.toString()
    }
}
