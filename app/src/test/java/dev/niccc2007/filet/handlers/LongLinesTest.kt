package dev.niccc2007.filet.handlers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A line past 20,000 characters is drawn uncoloured. See [LongLines]. */
class LongLinesTest {
    @Test
    fun `code-length lines are coloured, a minified one-line file is not`() {
        assertTrue(LongLines.coloured(0))
        assertTrue(LongLines.coloured(120))
        assertTrue(LongLines.coloured(20_000))
        assertFalse(LongLines.coloured(20_001))
        assertFalse(LongLines.coloured(395_500))
    }
}
