package dev.niccc2007.filet.browser

import androidx.compose.ui.unit.Constraints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LightTextTest {

    @Test
    fun `no limit is measured as unbounded`() {
        assertFalse(LightText.widthOnly(Constraints.Infinity).hasBoundedWidth)
    }

    @Test
    fun `a huge finite width does not throw and is unbounded`() {
        assertFalse(LightText.widthOnly(Int.MAX_VALUE / 2).hasBoundedWidth)
        assertFalse(LightText.widthOnly(LightText.BOUNDED_LIMIT).hasBoundedWidth)
    }

    @Test
    fun `a screen width is kept`() {
        val c = LightText.widthOnly(1080)
        assertTrue(c.hasBoundedWidth)
        assertEquals(1080, c.maxWidth)
        assertEquals(0, c.minWidth)
        assertFalse(c.hasBoundedHeight)
    }

    @Test
    fun `the widest bounded width still fits beside an unbounded height`() {
        assertEquals(LightText.BOUNDED_LIMIT - 1, LightText.widthOnly(LightText.BOUNDED_LIMIT - 1).maxWidth)
    }

    @Test
    fun `a negative width is zero`() {
        assertEquals(0, LightText.widthOnly(-12).maxWidth)
    }
}
