package dev.niccc2007.filet.docs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PdfWaitTest {
    private fun of(here: Boolean = true, opening: Boolean = false, open: Boolean = true, seen: Boolean = true, missing: Int? = null) = PdfWait.of(here, opening, open, seen, missing)

    @Test fun `opening and the first page are one wait`() {
        assertEquals(PdfWait.FIRST, of(opening = true, open = false, seen = false))
        assertEquals("open, nothing laid out", PdfWait.FIRST, of(seen = false))
        assertEquals("laid out, not drawn", PdfWait.FIRST, of(seen = false, missing = 0))
        assertNull("there", of())
    }

    @Test fun `later each page is waited for by itself`() {
        assertEquals(4, of(missing = 4))
        assertEquals(5, of(missing = 5))
    }

    @Test fun `a file still coming off its drive is not called heavy, nor one waiting for its password`() {
        assertNull(of(here = false, opening = true, open = false, seen = false))
        assertNull(of(open = false, seen = false))
    }
}
