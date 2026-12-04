package dev.niccc2007.filet.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The rule that decides which surfaces step aside for a camera hole. The numbers are a
 * 1080 x 2400 phone whose punch hole is 72 px across and 96 px deep, centred on the short edge.
 */
class CutoutRuleTest {

    private val wide = 2400

    /** The hole in landscape, mid-way down the left edge. */
    private val leftHole = PxBox(0, 504, 96, 576)

    @Test
    fun `a phone with no hole moves nothing`() {
        assertEquals(0 to 0, CutoutRule.sidePads(PxBox(0, 260, 1200, 1000), emptyList(), wide))
    }

    @Test
    fun `in landscape only the surface beside the hole steps aside, by the hole's depth`() {
        // The body runs past the hole's rows: it steps in.
        assertEquals(96 to 0, CutoutRule.sidePads(PxBox(0, 260, 1200, 1000), listOf(leftHole), wide))
        // The tab strip and the path bar sit above it: they keep the whole width.
        assertEquals(0 to 0, CutoutRule.sidePads(PxBox(0, 96, wide, 170), listOf(leftHole), wide))
        assertEquals(0 to 0, CutoutRule.sidePads(PxBox(0, 180, wide, 260), listOf(leftHole), wide))
    }

    @Test
    fun `a surface away from the edge is not moved, and one partly over the hole moves by the overlap`() {
        assertEquals(0 to 0, CutoutRule.sidePads(PxBox(600, 260, 2400, 1000), listOf(leftHole), wide))
        assertEquals(56 to 0, CutoutRule.sidePads(PxBox(40, 260, 600, 1000), listOf(leftHole), wide))
    }

    @Test
    fun `turned the other way the hole is on the right, and so is the padding`() {
        val rightHole = PxBox(2304, 504, 2400, 576)
        assertEquals(0 to 96, CutoutRule.sidePads(PxBox(1200, 260, 2400, 1000), listOf(rightHole), wide))
    }

    @Test
    fun `in portrait a hole on the top edge never moves anything sideways`() {
        val top = PxBox(504, 0, 576, 96)
        assertEquals(0 to 0, CutoutRule.sidePads(PxBox(0, 96, 1080, 200), listOf(top), 1080))
        // A corner hole in the status bar's band: the rows start below it.
        val corner = PxBox(0, 0, 100, 96)
        assertEquals(0 to 0, CutoutRule.sidePads(PxBox(0, 96, 1080, 200), listOf(corner), 1080))
    }

    // The side bar's lines: a 96 px deep hole at rows 504-576, a side bar from the screen's edge,
    // rows that pad their content 39 px (14 dp at 2.75x), a 11 px gap and an 11 px least overlap.

    @Test
    fun `a line beside the hole steps its content just past it`() {
        val row = PxBox(0, 490, 650, 562)
        // Content would start at 39; it must start at 96 + 11 = 107.
        assertEquals(68 to 0, CutoutRule.lineInsets(row, listOf(leftHole), wide, 39, 11, 11))
    }

    @Test
    fun `a line the hole does not reach keeps its place`() {
        val above = PxBox(0, 400, 650, 472)
        val below = PxBox(0, 600, 650, 672)
        assertEquals(0 to 0, CutoutRule.lineInsets(above, listOf(leftHole), wide, 39, 11, 11))
        assertEquals(0 to 0, CutoutRule.lineInsets(below, listOf(leftHole), wide, 39, 11, 11))
    }

    @Test
    fun `a hole grazing a line's edge leaves it where it is`() {
        // Shares 6 px of the line's height, under the 11 px least.
        val grazed = PxBox(0, 570, 650, 642)
        assertEquals(0 to 0, CutoutRule.lineInsets(grazed, listOf(leftHole), wide, 39, 11, 11))
    }

    @Test
    fun `a line whose content is already clear does not move`() {
        // A card's heading 30 px in from the edge, padded 120 px: content at 150, past the hole.
        val heading = PxBox(30, 500, 650, 560)
        assertEquals(0 to 0, CutoutRule.lineInsets(heading, listOf(leftHole), wide, 120, 11, 11))
    }

    @Test
    fun `a line away from the edge the hole is on never moves`() {
        // The list, beside the side bar: the hole does not reach into it.
        assertEquals(0 to 0, CutoutRule.lineInsets(PxBox(700, 490, 2400, 562), listOf(leftHole), wide, 39, 11, 11))
    }

    @Test
    fun `the dock leaves empty the slot the hole is beside`() {
        // A dock from the top bar's foot (row 300), 154 px wide, 113 px slots (41 dp).
        val dock = PxBox(0, 300, 154, 1000)
        // The hole's rows 504-576 are 204-276 into the dock: slot 1 (113-226) and slot 2 (226-339).
        assertEquals(1..2, CutoutRule.slotsBeside(dock, listOf(leftHole), wide, 113, 11))
    }

    @Test
    fun `a hole that only grazes a slot does not empty it`() {
        // Hole rows 504-576 against slots from row 280: 224-296, so slot 1 shares 2 px.
        val dock = PxBox(0, 280, 154, 1000)
        assertEquals(2..2, CutoutRule.slotsBeside(dock, listOf(leftHole), wide, 113, 11))
    }

    @Test
    fun `a dock on the far edge from the hole keeps every slot`() {
        val rightDock = PxBox(2246, 300, 2400, 1000)
        assertEquals(null, CutoutRule.slotsBeside(rightDock, listOf(leftHole), wide, 113, 11))
        assertEquals(null, CutoutRule.slotsBeside(PxBox(0, 300, 154, 1000), emptyList(), wide, 113, 11))
    }
}
