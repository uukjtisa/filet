package dev.niccc2007.filet.readers.marks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkFindTest {

    private fun mark(text: String, words: String, nth: Int = 0): Mark {
        val l = MarkFind.Letters(text)
        var at = text.indexOf(words)
        repeat(nth) { at = text.indexOf(words, at + 1) }
        val r = at until at + words.length
        val (b, a) = MarkFind.contextOf(l, r)
        return Mark("1", words, b, a, share = at.toFloat() / text.length)
    }

    private fun found(text: String, m: Mark) = MarkFind.find(MarkFind.Letters(text), m)?.let { text.substring(it.first, it.last + 1) }

    @Test fun `every case of the table the pages are held to`() {
        val rows = org.json.JSONArray(javaClass.getResourceAsStream("/marks/table.json")!!.readBytes().toString(Charsets.UTF_8))
        for (i in 0 until rows.length()) rows.getJSONObject(i).let { r ->
            val text = r.getString("text")
            val q = MarkFind.find(MarkFind.Letters(text), Mark("1", r.getString("words"), r.getString("before"), r.getString("after")))
            if (r.has("from")) assertEquals(r.getString("why"), r.getInt("from"), q?.first)
            else assertEquals(r.getString("why"), if (r.isNull("found")) null else r.getString("found"), q?.let { text.substring(it.first, it.last + 1) })
        }
    }

    @Test fun `the same words are found where lines break differently`() {
        val m = mark("The beds along the north wall get the morning light.", "north wall get")
        assertEquals("north\nwall  get", found("The beds along the\tnorth\nwall  get the morn-\ning light.", m))
        assertEquals("nor-\nth wall get", found("The beds along the nor-\nth wall get the morning light.", m))
    }

    @Test fun `a ligature is the letters it stands for`() {
        val m = mark("the first office floor", "first office")
        assertEquals("ﬁrst oﬃce", found("the ﬁrst oﬃce ﬂoor", m))
        assertEquals("ﬁrst oﬃce ﬂoor", found("the ﬁrst oﬃce ﬂoor", mark("the first office floor", "first office floor")))
    }

    @Test fun `of the same words twice, the ones between the same neighbours`() {
        val text = "one cell of two. another cell of three. a last cell of four."
        for (n in 0..2) {
            val m = mark(text, "cell of", n)
            val moved = "Added before it all. " + text
            val at = MarkFind.find(MarkFind.Letters(moved), m)!!.first
            assertEquals(moved.indexOf(listOf("two", "three", "four")[n]) - "cell of ".length, at)
        }
    }

    @Test fun `with the same neighbours too, the nearest one`() {
        val text = "ab ".repeat(200)
        val m = Mark("1", "ab", "", "", share = 0.5f)
        val at = MarkFind.find(MarkFind.Letters(text), m)!!.first
        assertTrue(at in 280..320)
    }

    @Test fun `words that went are not found, and a short word elsewhere is not them`() {
        val m = mark("Plane the top edge by two millimetres.", "two")
        assertNull(found("Nothing like it here.", m))
        assertNull(found("Seeds: runner beans, two kinds of lettuce.", m))
        assertEquals("two", found("Now plane the top edge by two millimetres!", m))
    }

    @Test fun `a book of highlights comes back as it was written`() {
        val b = MarkBook(
            mine = listOf(Mark("a", "some “words”\nhere", "bef", "aft", 3, 0.25f, "epubcfi(/6/4!/2)", Hue.PINK, true, "A note\nof two lines", 99)),
            gone = listOf(Mark("f:0:3", "gone")), pages = listOf(PageMark(6, "", "Page 7", 0.3f, 5)),
        )
        assertEquals(b, MarkBook.read(b.write()))
        assertEquals(MarkBook(), MarkBook.read("not json"))
        assertEquals(MarkBook(), MarkBook.read(null))
    }

    @Test fun `the file's own can be changed and taken off, and Save leaves only the bookmarks`() {
        val file = listOf(Mark("f:0:3", "first words", "x", "y", hue = Hue.GREEN), Mark("f:0:30", "second words", "p", "q"))
        val changed = MarkBook().with(file[0].copy(hue = Hue.BLUE), emptyList(), file)
        assertEquals(setOf(Hue.BLUE, Hue.YELLOW), changed.shown(file).map { it.hue }.toSet())
        assertEquals(2, changed.shown(file).size)
        // Changed twice, it is still one.
        val again = changed.with(changed.mine.single().copy(note = "n"), emptyList(), file)
        assertEquals(1, again.mine.size)
        assertEquals(1, again.gone.size)
        val off = again.without(again.mine.single().id, file).without("f:0:30", file).paged(PageMark(2))
        assertEquals(emptyList<Mark>(), off.shown(file))
        assertTrue(off.unsaved)
        assertFalse(off.saved().unsaved)
        assertEquals(listOf(PageMark(2)), off.saved().pages)
        assertTrue(off.saved().paged(PageMark(2)).empty)
    }

    @Test fun `a new highlight takes the place of the ones it lies on`() {
        val file = listOf(Mark("f:0:3", "first words"))
        val b = MarkBook(mine = listOf(Mark("a", "old")))
        val next = b.with(Mark("b", "old first words"), listOf("a", "f:0:3"), file)
        assertEquals(listOf("b"), next.shown(file).map { it.id })
        assertEquals(listOf("f:0:3"), next.gone.map { it.id })
    }
}
