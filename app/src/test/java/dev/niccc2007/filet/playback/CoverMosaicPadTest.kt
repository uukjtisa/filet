package dev.niccc2007.filet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A small library's wall: real covers first, each once and spread out, the gaps drawn in the
 * library's own colours. See [CoverMosaic.pad].
 */
class CoverMosaicPadTest {

    private val side = CoverMosaic.SIDE
    private val target = CoverMosaic.HOME_WALL_MIN
    private val cols = CoverMosaic.WALL_COLS
    private val lanes = CoverMosaic.DRIFT_ROWS

    private fun cover(at: (x: Int, y: Int) -> Int) = IntArray(side * side) { at(it % side, it / side) }

    private val red = cover { x, y -> if ((x + y) % 3 == 0) 0xE03020 else 0xB02818 }
    private val grey = cover { x, y -> if ((x + y) % 3 == 0) 0x9A9A9A else 0x5C5C5C }

    private fun covers(slots: List<CoverMosaic.Slot>) =
        slots.withIndex().filter { it.value is CoverMosaic.Slot.Cover }.map { it.index to (it.value as CoverMosaic.Slot.Cover).index }

    private fun drawn(slots: List<CoverMosaic.Slot>) = slots.filterIsInstance<CoverMosaic.Slot.Drawn>()

    @Test
    fun `a few covers fill the wall, each shown once and in its turn`() {
        for (real in 1 until target) {
            val slots = CoverMosaic.pad(real, listOf("Abbey Road"), listOf(0xE03020))
            assertEquals("$real covers", target, slots.size)
            val placed = covers(slots)
            // Every real cover once, newest first along the wall.
            assertEquals("$real covers", (0 until real).toList(), placed.map { it.second })
            assertEquals("$real covers", target - real, drawn(slots).size)
        }
    }

    @Test
    fun `real covers spread over the still wall's rows and the moving wall's rows`() {
        for (real in 1 until target) {
            val at = CoverMosaic.spread(real, target)
            assertEquals(real, at.toSet().size)
            val stillRows = at.map { it / cols }.toSet().size
            val movingRows = at.map { it % lanes }.toSet().size
            assertEquals("$real covers on the still wall", minOf(real, target / cols), stillRows)
            assertEquals("$real covers on the moving wall", minOf(real, lanes), movingRows)
        }
    }

    @Test
    fun `five covers are not all in one moving row`() {
        // Evenly spaced, five in twenty-one land four apart: every one in the same drifting row.
        val at = CoverMosaic.spread(5, target)
        assertTrue(at.map { it % lanes }.toSet().size > 1)
    }

    @Test
    fun `no covers, no wall`() {
        assertTrue(CoverMosaic.pad(0, listOf("Abbey Road"), listOf(0xE03020)).isEmpty())
    }

    @Test
    fun `below a page's floor nothing is drawn in`() {
        val slots = CoverMosaic.pad(3, listOf("A"), listOf(0xE03020), minReal = CoverMosaic.PAGE_WALL_MIN)
        assertEquals(3, slots.size)
        assertTrue(drawn(slots).isEmpty())
        val enough = CoverMosaic.pad(4, listOf("A"), listOf(0xE03020), minReal = CoverMosaic.PAGE_WALL_MIN)
        assertEquals(target, enough.size)
    }

    @Test
    fun `a library that fills the wall is left as it is`() {
        val slots = CoverMosaic.pad(target, listOf("A"), listOf(0xE03020))
        assertEquals(target, slots.size)
        assertTrue(drawn(slots).isEmpty())
    }

    @Test
    fun `drawn tiles carry album initials, round and round, and a note when nothing is named`() {
        val letters = drawn(CoverMosaic.pad(1, listOf("abbey road", "  (Blue)", "5150"), listOf(0xE03020))).map { it.letter }
        assertEquals(listOf("A", "B", "5", "A", "B", "5"), letters.take(6))
        val unnamed = drawn(CoverMosaic.pad(1, emptyList(), listOf(0xE03020)))
        assertTrue(unnamed.all { it.letter == CoverMosaic.NOTE })
        assertEquals(null, CoverMosaic.initial("--"))
    }

    @Test
    fun `drawn tiles take the covers' colour and step it, so two side by side differ`() {
        val colours = CoverMosaic.fillerColours(listOf(red))
        val tiles = drawn(CoverMosaic.pad(1, listOf("A"), colours))
        // Red in, red out: the red channel leads on every drawn tile.
        for (t in tiles) {
            val r = t.colour shr 16 and 0xFF
            val g = t.colour shr 8 and 0xFF
            val b = t.colour and 0xFF
            assertTrue("red leads in ${Integer.toHexString(t.colour)}", r > g && r > b)
        }
        assertTrue(tiles.map { it.colour }.toSet().size > 1)
    }

    @Test
    fun `a grey library gets grey tiles, never an invented hue`() {
        val colours = CoverMosaic.fillerColours(listOf(grey, grey))
        for (c in colours) assertTrue("grey in ${Integer.toHexString(c)}", isGrey(c))
        for (t in drawn(CoverMosaic.pad(2, listOf("A"), colours))) {
            assertTrue(isGrey(t.colour))
            assertTrue(isGrey(t.ink))
        }
    }

    private fun isGrey(rgb: Int): Boolean {
        val r = rgb shr 16 and 0xFF
        val g = rgb shr 8 and 0xFF
        val b = rgb and 0xFF
        return r == g && g == b
    }
}
