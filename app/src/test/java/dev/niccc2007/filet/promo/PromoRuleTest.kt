package dev.niccc2007.filet.promo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromoRuleTest {
    private val day = PromoTimes.DAY
    private val t0 = 1_000 * day

    @Test fun firstCardWaitsThreeDays() {
        assertFalse(PromoTimes.timeIsRight(t0 + 3 * day - 1, t0, 0L, false))
        assertTrue(PromoTimes.timeIsRight(t0 + 3 * day, t0, 0L, false))
    }

    @Test fun neverUsedYetNeverComes() {
        assertFalse(PromoTimes.timeIsRight(t0 + 99 * day, 0L, 0L, false))
    }

    @Test fun afterLeavingItWaitsTwoWeeks() {
        val left = t0 + 5 * day
        val next = PromoTimes.nextAfter(Leave.LATER, left)!!
        assertEquals(left + 14 * day, next)
        assertFalse(PromoTimes.timeIsRight(next - 1, t0, next, false))
        assertTrue(PromoTimes.timeIsRight(next, t0, next, false))
    }

    @Test fun neverIsForGood() {
        assertNull(PromoTimes.nextAfter(Leave.NEVER, t0))
        assertFalse(PromoTimes.timeIsRight(t0 + 900 * day, t0, 0L, true))
    }

    @Test fun aWaitWrittenWhileTheClockWasAheadIsCutToAFullWait() {
        val now = t0 + 20 * day
        assertEquals(now + 14 * day, PromoTimes.repairedNext(now + 400 * day, now))
        assertEquals(now + 3 * day, PromoTimes.repairedNext(now + 3 * day, now))
        assertEquals(0L, PromoTimes.repairedNext(0L, now))
    }

    @Test fun aStartInTheFutureStartsTheThreeDaysAgain() {
        assertEquals(t0, PromoTimes.repairedSince(t0 + 50 * day, t0))
        assertEquals(t0, PromoTimes.repairedSince(t0, t0 + day))
    }

    @Test fun onlyHomeWithNothingElseAsking() {
        assertTrue(PromoRule.placeIsRight(Scene(onHome = true)))
        assertFalse(PromoRule.placeIsRight(Scene(onHome = false)))
        assertFalse(PromoRule.placeIsRight(Scene(onHome = true, fileOpen = true)))
        assertFalse(PromoRule.placeIsRight(Scene(onHome = true, question = true)))
        assertFalse(PromoRule.placeIsRight(Scene(onHome = true, picking = true)))
        assertFalse(PromoRule.placeIsRight(Scene(onHome = true, locker = true)))
    }

    @Test fun pagesRunInOrderAndLeaveOutWhatThePhoneHas() {
        assertEquals(listOf(Product.FDNT, Product.TRAWL, Product.PEEK), PromoRule.pages(false, false, false))
        assertEquals(listOf(Product.TRAWL, Product.PEEK), PromoRule.pages(true, false, false))
        assertEquals(listOf(Product.FDNT, Product.PEEK), PromoRule.pages(false, true, false))
        assertEquals(listOf(Product.FDNT, Product.TRAWL), PromoRule.pages(false, false, true))
    }

    @Test fun noPageLeftMeansNoCard() {
        assertTrue(PromoRule.pages(true, true, true).isEmpty())
    }

    @Test fun fdntIsMetByAnyOneSign() {
        assertFalse(PromoRule.fdntMet(false, false, false))
        assertTrue(PromoRule.fdntMet(true, false, false))
        assertTrue(PromoRule.fdntMet(false, true, false))
        assertTrue(PromoRule.fdntMet(false, false, true))
    }

    @Test fun pagesSurviveBeingStoredAsANumber() {
        for (mask in 1..7) assertEquals(mask, PromoRule.encode(PromoRule.decode(mask)))
        assertTrue(PromoRule.decode(0).isEmpty())
        assertEquals(listOf(Product.TRAWL), PromoRule.decode(PromoRule.encode(listOf(Product.TRAWL))))
    }

    @Test fun secondButtonNamesTheNextPageAndWrapsFromTheLast() {
        val all = listOf(Product.FDNT, Product.TRAWL, Product.PEEK)
        assertEquals("Next: Trawl", PromoRule.nextLabel(0, all))
        assertEquals("Next: Peek", PromoRule.nextLabel(1, all))
        assertEquals("Back to FDNT", PromoRule.nextLabel(2, all))
    }

    @Test fun everyProductHasAnAddressAndThreePoints() {
        for (p in Product.entries) {
            assertTrue(p.url.startsWith("https://"))
            assertEquals(3, p.points.size)
        }
    }
}
