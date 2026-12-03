package dev.niccc2007.filet.portal

import org.junit.Assert.assertEquals
import org.junit.Test

/** The order a send's sheet lists its files in. */
class PortalRowsTest {

    @Test fun `while it runs, the files on their way come first, then refused, waiting and up`() {
        val order = PortalRows.order(8, running = true, going = setOf(5, 3), up = setOf(0, 1), failed = setOf(2))
        assertEquals(listOf(3, 5, 2, 4, 6, 7, 0, 1), order)
    }

    @Test fun `a file with a piece still going stays on top even after another of its pieces was refused`() {
        assertEquals(listOf(1, 0, 2), PortalRows.order(3, running = true, going = setOf(1), up = emptySet(), failed = setOf(1)))
    }

    @Test fun `once it ends, the send's own order`() {
        assertEquals(listOf(0, 1, 2, 3), PortalRows.order(4, running = false, going = setOf(3), up = setOf(0), failed = setOf(1)))
    }
}
