package dev.niccc2007.filet.promo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromoMotionTest {
    @Test fun cameStartsAtNothingAndEndsAtOne() {
        assertEquals(0f, PromoMotion.came(0f, 0.3f, 0.5f), 0f)
        assertEquals(1f, PromoMotion.came(0.8f, 0.3f, 0.5f), 0f)
        assertEquals(1f, PromoMotion.came(5f, 0.3f, 0.5f), 0f)
        assertTrue(PromoMotion.came(0.4f, 0.3f, 0.5f) > 0.4f)
    }

    @Test fun popPassesItsSizeAndSettlesAtOne() {
        assertEquals(0f, PromoMotion.pop(0.3f, 0.3f, 0.5f), 0.0001f)
        assertEquals(1f, PromoMotion.pop(0.8f, 0.3f, 0.5f), 0.0001f)
        var past = false
        for (i in 0..50) if (PromoMotion.pop(0.3f + i * 0.01f, 0.3f, 0.5f) > 1f) past = true
        assertTrue(past)
    }

    @Test fun aSlowShortDragComesBack() {
        assertFalse(PromoMotion.sendsAway(0.10f, 200f))
    }

    @Test fun aFarDragOrAQuickFlickSendsItAway() {
        assertTrue(PromoMotion.sendsAway(0.17f, 0f))
        assertTrue(PromoMotion.sendsAway(0.01f, 2_000f))
    }

    @Test fun pullingUpGivesALittleOnlyAtRest() {
        assertEquals(0.25f, PromoMotion.pullGive(0f, -10f), 0f)
        assertEquals(1f, PromoMotion.pullGive(0.3f, -10f), 0f)
        assertEquals(1f, PromoMotion.pullGive(0f, 10f), 0f)
    }

    @Test fun aPageBesideTurnsAndShrinksButNeverPastAPage() {
        assertEquals(0f, PromoMotion.turn(0f), 0f)
        assertEquals(-26f, PromoMotion.turn(1f), 0f)
        assertEquals(1f, PromoMotion.size(0f), 0f)
        assertEquals(0.88f, PromoMotion.size(3f), 0.0001f)
        assertEquals(PromoMotion.size(-1f), PromoMotion.size(1f), 0f)
    }

    @Test fun theDotInFrontIsLong() {
        assertEquals(1f, PromoMotion.dot(1, 1f), 0f)
        assertEquals(0f, PromoMotion.dot(0, 1f), 0f)
        assertEquals(0.5f, PromoMotion.dot(1, 1.5f), 0f)
    }

    @Test fun nextWrapsAndSurvivesNoPages() {
        assertEquals(1, PromoMotion.after(0, 3))
        assertEquals(0, PromoMotion.after(2, 3))
        assertEquals(0, PromoMotion.after(0, 0))
    }
}
