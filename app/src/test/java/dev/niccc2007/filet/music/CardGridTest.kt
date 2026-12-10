package dev.niccc2007.filet.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Music's card grids at the widths a page actually has. See [CardGrid]. */
class CardGridTest {

    @Test
    fun `an upright phone is two across, as it always was`() {
        for (w in listOf(320, 360, 384, 393, 411, 412)) assertEquals("$w dp", 2, CardGrid.columns(w.toFloat()))
    }

    @Test
    fun `a phone on its side fits four`() {
        assertEquals(4, CardGrid.columns(800f))
    }

    @Test
    fun `a tablet on its side fits seven, each card about a phone's`() {
        assertEquals(7, CardGrid.columns(1280f))
        val across = CardGrid.columns(1000f)
        assertTrue("$across at 1000 dp", across in 5..7)
    }

    @Test
    fun `a card never drops below its phone size, and is never one across`() {
        for (w in 320..1600 step 7) {
            val n = CardGrid.columns(w.toFloat())
            val card = (w - 2 * CardGrid.SIDE - (n - 1) * CardGrid.GAP) / n
            assertTrue("$w dp gives $n of $card dp", n == 2 || card >= CardGrid.MIN_CARD)
            assertTrue(n >= 2)
        }
    }

    @Test
    fun `no width at all is still two across`() {
        assertEquals(2, CardGrid.columns(0f))
        assertEquals(2, CardGrid.columns(Float.NaN))
    }
}
