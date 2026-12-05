package dev.niccc2007.filet.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfReachTest {

    // A 124 dp card, 4 dp apart, 10 dp in, at 3x: a 1080 px phone shows the first three and part of a fourth.
    private val card = 372f
    private val gap = 12f
    private val pad = 30f

    @Test
    fun `the cards that show and two more read their covers, not the whole shelf`() {
        // 1080 - 30 = 1050 px past the first card's start: cards 0..2 start inside it, so three, then two ahead.
        assertEquals(5, ShelfReach.cards(0, 1080, card, gap, pad, 20))
        assertEquals(3, ShelfReach.cards(0, 1080, card, gap, pad, 20, ahead = 0))
    }

    @Test
    fun `scrolling brings the next cards in`() {
        val start = ShelfReach.cards(0, 1080, card, gap, pad, 20)
        val further = ShelfReach.cards(800, 1080, card, gap, pad, 20)
        assertEquals(7, further)
        assertTrue(further > start)
    }

    @Test
    fun `never more than the shelf holds, never less than nothing`() {
        assertEquals(4, ShelfReach.cards(10_000, 1080, card, gap, pad, 4))
        assertEquals(0, ShelfReach.cards(0, 1080, card, gap, pad, 0))
        // Not yet measured and nothing showing: only the ones ahead.
        assertEquals(2, ShelfReach.cards(0, 0, card, gap, pad, 20))
    }

    @Test
    fun `a card that starts exactly at the far edge does not show`() {
        // The far edge sits exactly where card 1 starts: card 0 shows, card 1 does not.
        assertEquals(1, ShelfReach.cards(0, (pad + card + gap).toInt(), card, gap, pad, 20, ahead = 0))
    }
}
