package dev.niccc2007.filet.readers.book

import dev.niccc2007.filet.readers.engine.DocReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookLookTest {
    @Test fun `books start as cream paper with a curl`() {
        val first = BookLook.read(null)
        assertEquals(BookLook.Paper.CREAM, first.paper)
        assertEquals(Turning.CURL, first.turning)
        assertEquals(100, first.size)
    }

    @Test fun `every choice is kept`() {
        val l = BookLook(140, BookLook.Font.SANS, BookLook.Lines.OPEN, BookLook.Margins.WIDE, BookLook.Paper.BLACK, Turning.SCROLL, edges = false, even = false, volumeKeys = true)
        assertEquals(l, BookLook.read(l.write()))
    }

    @Test fun `a part that can't be read is as at first, and the rest stands`() {
        assertEquals(BookLook(), BookLook.read("nonsense"))
        assertEquals(BookLook(size = 160, paper = BookLook.Paper.SEPIA), BookLook.read("""{"size":9000,"font":"COMIC","paper":"SEPIA","turning":3}"""))
    }

    @Test fun `sizes go by tens with a button and finely with a pinch, from 80 to 160`() {
        assertEquals(110, BookLook(size = 100).larger())
        assertNull(BookLook(size = 160).larger())
        assertNull(BookLook(size = 80).smaller())
        assertEquals(110, BookLook(size = 104).larger())
        assertEquals(100, BookLook(size = 104).smaller())
        assertEquals(listOf(80, 84, 104, 106, 160), listOf(10f, 84.4f, 103.2f, 106f, 400f).map(BookLook::sizeOf))
    }

    private fun entry(at: Float, depth: Int = 0) = DocReport.Entry("t$at", depth, "m", at)

    @Test fun `the seek bar knows its pages and chapters`() {
        assertEquals(listOf(0, 0, 50, 99, 99), listOf(-1f, 0f, 0.5f, 0.999f, 1f).map { BookPlace.pageAt(it, 100) })
        assertEquals(0, BookPlace.pageAt(0.5f, 0))
        val list = listOf(entry(0f), entry(0.2f), entry(0.25f, 1), entry(0.6f))
        assertEquals(listOf(0, 1, 2, 3), listOf(0.1f, 0.2f, 0.4f, 1f).map { BookPlace.entryAt(list, it) })
        assertEquals("no mark at the start, none for the parts of a chapter", listOf(0.2f, 0.6f), BookPlace.marks(list))
        assertEquals("a dictionary's thousand entries are no marks", emptyList<Float>(), BookPlace.marks((1..300).map { entry(it / 301f) }))
    }

    @Test fun `the way back stays for five turns`() {
        var b: BookPlace.Back? = BookPlace.Back("m", 4)
        repeat(5) { b = b?.turned() }
        assertEquals(5, b?.turns)
        assertNull(b?.turned())
        assertEquals(listOf("Last page of this chapter", "1 more turn in this chapter", "7 more turns in this chapter"), listOf(0, 1, 7).map(BookPlace::left))
    }

    @Test fun `a page of pictures never leaves the screen`() {
        assertEquals(Zoom(), Zoom(1.01f, 0.4f, 0.4f).held())
        assertEquals(Zoom(2f, 0.5f, -0.5f), Zoom(2f, 3f, -3f).held())
        assertEquals(5f, Zoom(9f).held().scale, 0f)
    }
}
