package dev.niccc2007.filet.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLookTest {

    private val all = HomeCards.ALL.map { it.id }

    @Test fun `everything but Storage stands under the second title`() {
        val runs = HomeRun.of(all) { true }
        assertEquals(listOf(listOf(HomeCards.STORAGE), all - HomeCards.STORAGE), runs.map { it.cards })
        assertEquals(listOf(false, true), runs.map { it.titled })
    }

    @Test fun `Storage moved down or hidden leaves no card without a title and no title without a card`() {
        val moved = HomeRun.of(listOf(HomeCards.CATEGORIES, HomeCards.STORAGE, HomeCards.BIN)) { true }
        assertEquals(listOf(true, false, true), moved.map { it.titled })
        assertEquals(1, HomeRun.of(all - HomeCards.STORAGE) { true }.size)
        assertFalse("nothing in it draws", HomeRun.of(listOf(HomeCards.STORAGE, HomeCards.BIN)) { it != HomeCards.BIN }.last().titled)
        assertFalse("the reminder says its own name", HomeRun.of(listOf(HomeCards.CACHE)) { true }.single().titled)
        assertEquals(emptyList<HomeRun>(), HomeRun.of(emptyList()) { true })
    }

    @Test fun `a folded one stays in its place, and only neighbours share a row`() {
        fun drawn(vararg shut: String) = HomeRun.stretches(listOf("a", "b", "c", "d")) { it in shut }.map { it.ids.joinToString(" ") }
        assertEquals(listOf("a", "b", "c", "d"), drawn())
        assertEquals(listOf("a", "b", "c", "d"), drawn("c"))
        assertEquals(listOf("a", "b c", "d"), drawn("b", "c"))
        assertEquals(listOf("a", "b", "c d"), drawn("c", "d"))
        assertEquals(listOf("a", "b", "c d"), drawn("a", "c", "d"))
        assertEquals(listOf("a b c d"), drawn("a", "b", "c", "d"))
        assertEquals(listOf(false, true, false), HomeRun.stretches(listOf("a", "b", "c", "d")) { it in setOf("b", "c") }.map { it.folded })
    }

    @Test fun `up to three folded ones share a row, and four make two of two`() {
        assertEquals(listOf(emptyList(), listOf(1), listOf(2), listOf(3), listOf(2, 2), listOf(2, 2, 1)), (0..5).map { HomeRun.rows(it, narrow = false) })
        assertEquals(listOf(2, 1), HomeRun.rows(3, narrow = true))
        for (n in 0..9) for (narrow in listOf(true, false)) assertEquals(n, HomeRun.rows(n, narrow).sum())
    }

    @Test fun `each look starts on the folded look that matches it, and unknown words read as that`() {
        assertEquals(HomeLook.CARDS, HomeLook.of(null))
        assertEquals(FoldedLook.SMALL, FoldedLook.of(null, HomeLook.CARDS))
        assertEquals(FoldedLook.SPLIT, FoldedLook.of("sideways", HomeLook.LINES))
        for (l in FoldedLook.entries) assertEquals(l, FoldedLook.of(l.key, HomeLook.CARDS))
        assertTrue(FoldedLook.entries.map { it.key }.toSet().size == FoldedLook.entries.size)
    }

    @Test fun `a card's fold goes by the card's own id`() {
        assertEquals(
            listOf(HomeCards.ARRIVED, HomeCards.OPENED, HomeCards.BIN, HomeCards.CATEGORIES),
            listOf(HomeFolds.ARRIVED, HomeFolds.OPENED, HomeFolds.BIN, HomeFolds.CATEGORIES),
        )
    }
}
