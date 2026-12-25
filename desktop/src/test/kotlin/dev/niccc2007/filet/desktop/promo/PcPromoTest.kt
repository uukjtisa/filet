package dev.niccc2007.filet.desktop.promo

import dev.niccc2007.filet.promo.Leave
import dev.niccc2007.filet.promo.PromoTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PcPromoTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = PromoTimes.DAY
    private fun store() = PcPromoStore(tmp.root.toPath().resolve("a/card.properties"))

    @Test
    fun `a PC with Peek has RedDot too, so there is no card`() {
        assertEquals(PcProduct.entries, PcPromoRule.pages(peekHere = false, redDotSeen = false))
        assertEquals(listOf(PcProduct.PEEK), PcPromoRule.pages(peekHere = false, redDotSeen = true))
        assertTrue(PcPromoRule.pages(peekHere = true, redDotSeen = false).isEmpty())
    }

    @Test
    fun `it first comes after three days, then two weeks after it was left`() {
        val t = 1_000L * day
        assertFalse(store().isTime(t))
        assertFalse(store().isTime(t + 2 * day))
        assertTrue(store().isTime(t + 3 * day))
        store().left(Leave.LATER, t + 3 * day)
        assertFalse(store().isTime(t + 16 * day))
        assertTrue(store().isTime(t + 17 * day))
    }

    @Test
    fun `don't show again is for good`() {
        val t = 1_000L * day
        store().isTime(t)
        store().left(Leave.NEVER, t + 5 * day)
        assertFalse(store().isTime(t + 5_000 * day))
    }

    @Test
    fun `a clock that ran ahead doesn't keep it away for years`() {
        val t = 1_000L * day
        store().isTime(t)
        store().left(Leave.LATER, t + 4_000 * day)
        assertFalse(store().isTime(t + 10 * day))
        assertTrue(store().isTime(t + 24 * day))
    }

    @Test
    fun `every picture is in the tool, and every page leads somewhere`() {
        for (f in listOf("peek.jpg", "reddot.jpg", "reddot_icon.png")) assertNotNull(f, javaClass.getResource("/promo/$f"))
        for (p in PcProduct.entries) assertTrue(p.url.startsWith("https://github.com/uukjtisa/"))
    }
}
