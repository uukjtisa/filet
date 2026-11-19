package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A double tap on nothing goes up a folder; one on a row never does. See [EmptyTap]. */
class EmptyTapTest {
    // Three rows of 50 from the top of the list.
    private val rows = listOf(0L..50L, 50L..100L, 100L..150L)

    @Test
    fun `below the last row is empty`() {
        assertTrue(EmptyTap.empty(151f, rows))
        assertTrue(EmptyTap.empty(900f, rows))
    }

    @Test
    fun `on any row is not`() {
        assertFalse(EmptyTap.empty(0f, rows))
        assertFalse(EmptyTap.empty(75f, rows))
        assertFalse(EmptyTap.empty(149.5f, rows))
    }

    @Test
    fun `a gap between rows and the space above the first are empty`() {
        val gapped = listOf(120L..170L, 180L..230L)
        assertTrue(EmptyTap.empty(60f, gapped))
        assertTrue(EmptyTap.empty(175f, gapped))
        assertFalse(EmptyTap.empty(200f, gapped))
    }

    @Test
    fun `an empty folder is empty everywhere`() {
        assertTrue(EmptyTap.empty(10f, emptyList()))
    }

    @Test
    fun `a top padding pushes the rows down by the viewport's negative start`() {
        assertEquals(40L..90L, EmptyTap.span(offset = 0, size = 50, viewportStart = -40))
        assertEquals(0L..50L, EmptyTap.span(offset = 0, size = 50, viewportStart = 0))
    }
}
