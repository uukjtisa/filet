package dev.niccc2007.filet.readers.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnRuleTest {
    @Test fun `the sides turn and the middle doesn't, the other way round in a book read backwards`() {
        assertEquals(listOf(-1, -1, 0, 0, 1, 1), listOf(0f, 0.33f, 0.35f, 0.65f, 0.67f, 1f).map { TurnRule.tap(it, false) })
        assertEquals(listOf(1, 0, -1), listOf(0.1f, 0.5f, 0.9f).map { TurnRule.tap(it, true) })
    }

    @Test fun `a drag to the left turns on, and follows the finger`() {
        assertEquals(1, TurnRule.way(-10f, false))
        assertEquals(-1, TurnRule.way(10f, false))
        assertEquals(-1, TurnRule.way(-10f, true))
        assertEquals(0.25f, TurnRule.along(-100f, 400f, 1, false), 1e-6f)
        assertEquals(0.25f, TurnRule.along(100f, 400f, -1, false), 1e-6f)
        assertEquals(0.25f, TurnRule.along(100f, 400f, 1, true), 1e-6f)
        assertEquals("dragged back past where it began", 0f, TurnRule.along(50f, 400f, 1, false), 0f)
        assertEquals(1f, TurnRule.along(-900f, 400f, 1, false), 0f)
        assertEquals(0f, TurnRule.along(-10f, 0f, 1, false), 0f)
    }

    @Test fun `let go early it falls back, unless it was flicked`() {
        assertFalse(TurnRule.goes(0.2f, 0f))
        assertTrue(TurnRule.goes(0.23f, 0f))
        assertTrue(TurnRule.goes(0.05f, 2f))
        assertFalse(TurnRule.goes(0.9f, -2f))
    }

    @Test fun `a turn lasts by what is left of it, and never snaps`() {
        assertEquals(460, TurnRule.lasts(Turning.CURL, false, 0f, 1f))
        assertEquals(620, TurnRule.lasts(Turning.CURL, true, 0f, 1f))
        assertEquals(220, TurnRule.lasts(Turning.SLIDE, true, 0f, 1f))
        assertEquals(230, TurnRule.lasts(Turning.CURL, false, 0.5f, 1f))
        assertEquals(161, TurnRule.lasts(Turning.CURL, false, 0.95f, 1f))
        assertEquals(0f, TurnRule.ease(0f), 0f)
        assertEquals(1f, TurnRule.ease(1f), 0f)
        assertTrue(TurnRule.ease(0.5f) > 0.75f)
    }

    @Test fun `the fold crosses the page, and the turned part follows it`() {
        val flat = TurnRule.curl(0f, 400f, 1f)
        assertEquals(400f, flat.fold, 0f)
        assertEquals("nothing turned yet", 400f, flat.edge, 0f)
        val half = TurnRule.curl(0.5f, 400f, 1f)
        assertEquals(200f, half.fold, 0f)
        assertEquals("its edge has reached the far side", 0f, half.edge, 0f)
        assertEquals(26f, half.lean, 1e-3f)
        val over = TurnRule.curl(1f, 400f, 2f)
        assertEquals(0f, over.fold, 0f)
        assertEquals(-60f, over.edge, 0f)
        for (i in 0..20) TurnRule.curl(i / 20f, 400f, 1f).let { assertTrue(it.edge <= it.fold) }
    }

    @Test fun `on the spine a leaf stands up and lies down`() {
        assertEquals(1f, TurnRule.leaf(0f).width, 1e-6f)
        assertFalse(TurnRule.leaf(0.49f).risen)
        assertTrue(TurnRule.leaf(0.51f).risen)
        assertEquals(0f, TurnRule.leaf(0.5f).width, 1e-6f)
        assertEquals(1f, TurnRule.leaf(1f).width, 1e-6f)
    }
}
