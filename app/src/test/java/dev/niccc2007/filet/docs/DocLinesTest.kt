package dev.niccc2007.filet.docs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocLinesTest {

    @Test
    fun `a picture taller than a line makes the lines grow`() {
        assertTrue(DocLines.growFor(tallestDp = 80f, lineDp = 21f))
    }

    @Test
    fun `pictures no taller than a line keep the paragraph's line height`() {
        assertFalse(DocLines.growFor(tallestDp = 18f, lineDp = 21f))
        assertFalse(DocLines.growFor(tallestDp = 21.3f, lineDp = 21f))
    }
}
