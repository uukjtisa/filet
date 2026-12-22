package dev.niccc2007.filet.readers.pdf

import dev.niccc2007.filet.docs.PdfPaging
import dev.niccc2007.filet.readers.engine.DocReport.Spots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPlaceTest {
    // Two pages of 1000 by 1400 with 20 at each side, 10 between them, on a screen of 1040 by 2000.
    private val pages = listOf(PdfPlace.Page(3, -400f, 1400f), PdfPlace.Page(4, 1010f, 1400f))
    private fun at(v: PdfPaging.View = PdfPaging.View()) = PdfPlace(v, 1040f, 2000f, 20f, pages)

    @Test fun `a spot on the screen is a share of the page under it`() {
        at().page(520f, 300f)!!.let { assertEquals(3, it.page); assertEquals(.5f, it.x, .001f); assertEquals(.5f, it.y, .001f) }
        at().page(20f, 1010f)!!.let { assertEquals(4, it.page); assertEquals(0f, it.x, .001f); assertEquals(0f, it.y, .001f) }
        assertEquals("between them, the nearer one's edge", 3, at().page(520f, 1002f)!!.page)
        assertEquals("in the margin, the page's edge", 0f, at().page(3f, 300f)!!.x, .001f)
        assertNull(PdfPlace(PdfPaging.View(), 1040f, 2000f, 20f, emptyList()).page(1f, 1f))
    }

    @Test fun `there and back, zoomed and moved`() {
        val p = at(PdfPaging.View(scale = 2.5f, tx = -180f))
        for ((x, y) in listOf(100f to 200f, 700f to 900f, 1000f to 1900f)) {
            val a = p.page(x, y)!!
            val s = p.picked(Spots(false, listOf(Spots.Box(a.page, a.x, a.y, a.x, a.y)), Spots.Spot(a.page, a.x, a.y, .01f), null, swapped = false, back = false), moving = false).start!!
            assertEquals(x, s.x * 1040f, .5f)
            assertEquals(y, s.y * 2000f, .5f)
            assertEquals("the line's height grows with it", .01f * 1400f * 2.5f / 2000f, s.height, .0001f)
        }
    }

    @Test fun `an end out of sight has no handle, and the bar goes by what is seen`() {
        val s = Spots(false, listOf(Spots.Box(3, .1f, .1f, .9f, .2f), Spots.Box(3, .1f, .5f, .6f, .6f)), Spots.Spot(3, .1f, .2f, .02f), Spots.Spot(3, .6f, .6f, .02f), swapped = false, back = false)
        val p = at().picked(s, moving = false)
        assertNull("scrolled off the top", p.start)
        assertNotNull(p.end)
        assertEquals(300f / 2000f, p.top, .001f)
        assertEquals(620f / 1040f, p.right, .001f)
        val gone = at().picked(s.copy(boxes = listOf(Spots.Box(9, 0f, 0f, 1f, 1f)), start = Spots.Spot(9, 0f, 0f, 0f), end = null), moving = false)
        assertEquals(listOf(0f, 0f, 1f, 1f), listOf(gone.left, gone.top, gone.right, gone.bottom))
    }

    @Test fun `what is found is only scrolled to when it can't be seen`() {
        assertTrue(at().sees(Spots.Box(3, .2f, .6f, .3f, .61f)))
        assertFalse("above the screen", at().sees(Spots.Box(3, .2f, .1f, .3f, .11f)))
        assertFalse("at its foot, where the bars are", at().sees(Spots.Box(4, .2f, .65f, .3f, .66f)))
        assertFalse("on a page not laid out", at().sees(Spots.Box(9, .2f, .1f, .3f, .11f)))
    }
}
