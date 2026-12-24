package dev.niccc2007.filet.readers.marks

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrixColorFilter
import dev.niccc2007.filet.docs.Block
import dev.niccc2007.filet.docs.Doc
import dev.niccc2007.filet.docs.Span
import dev.niccc2007.filet.readers.book.BookLook
import dev.niccc2007.filet.readers.engine.DocPaper
import dev.niccc2007.filet.readers.page.ReaderMail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Highlights where they are shown and told: the text view, the paper, and what a page says of a selection. */
class MarkViewsTest {

    private val doc = Doc(
        listOf(
            Block.Para("The garden plan", level = 1),
            Block.Para("Water early, before nine.", spans = listOf(Span(0, 5, dev.niccc2007.filet.docs.Mark.HIGHLIGHT, argb = 0xFFFFFF00), Span(6, 11, dev.niccc2007.filet.docs.Mark.HIGHLIGHT, argb = 0xFFC0C0C0))),
            Block.Table(listOf(listOf("Cell one", "Cell two"), listOf("Cell three", "Cell four"))),
        ),
    )
    private fun Doc.marked() = blocks.flatMapIndexed { i, b ->
        fun of(t: String, s: List<Span>) = s.filter { it.href.startsWith(DocMarks.LINK) }.map { i to t.substring(it.from, it.to) }
        when (b) {
            is Block.Para -> of(b.text, b.spans)
            is Block.Table -> b.rows.flatMapIndexed { r, row -> row.flatMapIndexed { c, t -> of(t, b.rich.getOrNull(r)?.getOrNull(c)?.spans.orEmpty()) } }
            else -> emptyList()
        }
    }

    @Test fun `a highlight lies on every block and cell its words are in`() {
        val d = DocMarks(doc)
        val out = d.with(listOf(Mark("a", "plan\nWater early"), Mark("b", "two\nCell three", hue = Hue.PINK, under = true)), dark = false)
        assertEquals(listOf(0 to "plan", 1 to "Water early", 2 to "two", 2 to "Cell three"), out.marked())
        assertEquals(0, d.blockOf(Mark("a", "plan\nWater early")))
        // The file's own yellow is ours to draw, and a grey is the author's.
        val argb = (out.blocks[1] as Block.Para).spans.filter { it.style == dev.niccc2007.filet.docs.Mark.HIGHLIGHT }.map { it.argb }
        assertEquals(listOf(0xFFC0C0C0, 0xFFFFE98A), argb)
    }

    @Test fun `what is selected is told with its neighbours and what it lies on`() {
        val m = DocMarks(doc).marking("early, before", near = 1, marks = listOf(Mark("a", "Water early"), Mark("b", "nine")))!!
        assertEquals("early, before", m.words)
        assertEquals("ThegardenplanWater", m.before)
        assertEquals(listOf("a"), m.over)
        assertEquals("the text has no pages, so it names none", -1, m.item)
        assertNull(DocMarks(doc).marking("not in it", 0, emptyList()))
        val kept = MarkBook.read(MarkBook(mine = listOf(Mark("a", m.words, item = m.item))).write())
        assertEquals("and none is made up when it is read back", -1, kept.mine.single().item)
    }

    @Test fun `highlights are told in the order they are read, whichever view they were made in`() {
        val d = DocMarks(doc)
        val at = listOf("Cell four", "nine", "garden").map { d.at(Mark(it, it))!! }
        assertEquals(at.sortedDescending(), at)
        assertNull(d.at(Mark("x", "not in it")))
    }

    private fun through(p: DocPaper, c: Color): Color {
        val m = (paperFilter(p) as ColorMatrixColorFilter).let { f -> f.copyColorMatrix().values }
        fun row(i: Int) = ((m[i * 5] * c.red + m[i * 5 + 1] * c.green + m[i * 5 + 2] * c.blue) + m[i * 5 + 4] / 255f).coerceIn(0f, 1f)
        return Color(row(0), row(1), row(2))
    }
    private fun near(a: Color, b: Color) = assertTrue("$a $b", kotlin.math.abs(a.red - b.red) < .02f && kotlin.math.abs(a.green - b.green) < .02f && kotlin.math.abs(a.blue - b.blue) < .02f)

    @Test fun `white becomes the paper and black the ink, on light and on dark`() {
        for (p in listOf(DocPaper(Color.Black, Color(0xFFB9B6AF), dark = true), DocPaper(Color(0xFFEFE0C2), Color(0xFF43331F), dark = false), DocPaper(Color(0xFF161614), Color(0xFFE8E6E1), dark = true))) {
            near(p.ground, through(p, Color.White))
            near(p.ink, through(p, Color.Black))
        }
        val red = through(DocPaper(Color.Black, Color.White, dark = true), Color(0.6f, 0f, 0f))
        assertTrue("red stays red", red.red > red.green && red.red > red.blue)
    }

    @Test fun `a selection told by a page is taken whole or not at all`() {
        val m = ReaderMail.marking("""{"words":"some words","before":"a","after":"b","item":3,"share":0.5,"spot":"epubcfi(/6/4)","label":"One","over":["x"]}""")!!
        assertEquals(listOf("some words", 3, "epubcfi(/6/4)", "One", listOf("x")), listOf(m.words, m.item, m.spot, m.label, m.over))
        for (bad in listOf(null, "null", "0", "{}", """{"words":"  "}""", """{"words":"a","item":-1}""", """{"words":"a","share":2}""")) assertNull("$bad", ReaderMail.marking(bad))
        assertNull(ReaderMail.read("""{"is":"sheets","counts":"own 1.5 22 true true 1.06:1,4,x"}"""))
        assertTrue(ReaderMail.read("""{"is":"sheets","counts":"own 1.5 22 true true 1.06:1,4,11"}""") != null)
    }

    @Test fun `how a book counts its pages is kept, and the last ways it was counted`() {
        val look = BookLook(pages = BookLook.Pages.FIXED)
        assertEquals(look, BookLook.read(look.write()))
        assertEquals(BookLook.Pages.TEXT, BookLook.read("{}").pages)
        val b = listOf("a 1:1,2", "b 1:3,4", "a 1:5,6").fold(MarkBook()) { b, s -> b.counted(s) }
        assertEquals("b 1:3,4|a 1:5,6", b.sheets)
        assertEquals(b, MarkBook.read(b.write()))
    }
}
