package dev.niccc2007.filet.browser

import dev.niccc2007.filet.browser.OneHand.HeadingShows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * A page's heading never leaves its list item empty in one-handed mode (#79). A first item of no
 * height reads to a lazy list as scrolled past, and the band then shut at every pull.
 */
class HandedUpHeadingTest {

    /** Every density bucket Android draws at, ldpi (0.75 px per dp) up. */
    private val densities = listOf(0.75f, 1f, 1.5f, 2f, 2.625f, 3f, 3.5f, 4f)

    @Test
    fun `without the band a heading is drawn whole`() {
        assertEquals(HeadingShows.WHOLE, OneHand.headingShows(banded = false, rest = false))
        assertEquals(HeadingShows.WHOLE, OneHand.headingShows(banded = false, rest = true))
    }

    @Test
    fun `with the band a heading keeps its controls`() {
        assertEquals(HeadingShows.REST, OneHand.headingShows(banded = true, rest = true))
    }

    @Test
    fun `with the band and nothing else a heading keeps room, not nothing`() {
        assertEquals(HeadingShows.ROOM, OneHand.headingShows(banded = true, rest = false))
    }

    @Test
    fun `a heading's item is never 0 px, whatever the band and the density`() {
        for (banded in listOf(false, true)) for (rest in listOf(false, true)) {
            if (OneHand.headingShows(banded, rest) != HeadingShows.ROOM) continue
            for (density in densities) {
                // Compose rounds a dp size to whole pixels.
                val px = (OneHand.HANDED_UP_HEADING_DP * density).roundToInt()
                assertTrue("banded=$banded rest=$rest at $density px/dp: $px px", px >= 1)
            }
        }
    }

    @Test
    fun `the room stays too small to be seen`() {
        assertTrue(OneHand.HANDED_UP_HEADING_DP <= 1f)
    }
}
