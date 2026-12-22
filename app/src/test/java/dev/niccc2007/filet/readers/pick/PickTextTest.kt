package dev.niccc2007.filet.readers.pick

import dev.niccc2007.filet.readers.engine.DocReport.Picked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PickTextTest {
    private val a = Picked.End(.1f, .2f, .03f)
    private val b = Picked.End(.6f, .4f, .03f)
    private fun picked(kind: Picked.Kind = Picked.Kind.CELLS, cells: Picked.Cells = Picked.Cells(4, 1, 9, 4), swapped: Boolean = false) =
        Picked(kind, a, b, .1f, .2f, .6f, .4f, swapped, back = false, moving = false, cells)

    @Test fun `cells are named as a sheet names them`() {
        assertEquals("B5:E10", PickText.label(picked()))
        assertEquals("B5", PickText.label(picked(cells = Picked.Cells(4, 1, 4, 1))))
        assertEquals("Column AA", PickText.label(picked(Picked.Kind.COLUMNS, Picked.Cells(0, 26, 99, 26))))
        assertEquals("A:C", PickText.label(picked(Picked.Kind.COLUMNS, Picked.Cells(0, 0, 99, 2))))
        assertEquals("Row 3", PickText.label(picked(Picked.Kind.ROWS, Picked.Cells(2, 0, 2, 9))))
        assertEquals("3:7", PickText.label(picked(Picked.Kind.ROWS, Picked.Cells(2, 0, 6, 9))))
        assertEquals("All cells", PickText.label(picked(Picked.Kind.SHEET)))
        assertEquals("", PickText.label(picked(Picked.Kind.TEXT)))
    }

    @Test fun `a handle dragged past the other holds the other end`() {
        assertEquals(b, PickText.end(picked(), end = true, dragged = true))
        assertEquals(a, PickText.end(picked(swapped = true), end = true, dragged = true))
        assertEquals(b, PickText.end(picked(swapped = true), end = false, dragged = true))
        assertEquals("let go of, each is its own again", b, PickText.end(picked(swapped = true), end = true, dragged = false))
    }

    @Test fun `the bar is over the selection, or under it, or in the middle, and always on the screen`() {
        fun at(l: Float, t: Float, r: Float, bottom: Float, place: PickBar = PickBar.BESIDE) =
            PickText.bar(place, floatArrayOf(l, t, r, bottom), 1080, 2000, 700, 120, gap = 36, handle = 100, side = 24)
        assertEquals(190 to 844, at(400f, 1000f, 680f, 1060f))
        assertEquals("no room above", 190 to 200, at(400f, 40f, 680f, 100f))
        assertEquals("the whole page", 190 to 940, at(0f, 0f, 1080f, 2000f))
        assertEquals("at the left edge", 24, at(0f, 1000f, 60f, 1060f).first)
        assertEquals("at the right edge", 1080 - 700 - 24, at(1040f, 1000f, 1080f, 1060f).first)
        assertEquals(190 to 2000 - 120 - 36, at(400f, 1000f, 680f, 1060f, PickBar.FOOT))
        val (x, y) = PickText.bar(PickBar.BESIDE, floatArrayOf(0f, 0f, 300f, 90f), 300, 90, 700, 120, 36, 100, 24)
        assertTrue("wider than the screen", x == 24 && y == 24)
    }

    @Test fun `a cut copy says so`() {
        assertEquals("Copied", PickText.copied(12, 300_000))
        assertEquals("Copied the first 300,000 letters", PickText.copied(300_000, 300_000))
    }
}
