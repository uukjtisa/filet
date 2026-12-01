package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.text.Clusters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The highlighter starts every span where a character starts. A span is drawn as one run, so one
 * that began on a vowel sign drew the sign alone. See [Clusters].
 */
class FiletAnalyzerTest {

    private fun spanStarts(ext: String, text: String): List<List<Int>> {
        val styles = FiletAnalyzer(Syntax.forExtension(ext)).styles(StringBuilder(text)) { false }
        val reader = styles.spans.read()
        return text.split('\n').indices.map { line -> reader.getSpansOnLine(line).map { it.column } }
    }

    private fun assertWhole(ext: String, text: String) {
        val lines = text.split('\n')
        spanStarts(ext, text).forEachIndexed { i, cols ->
            for (col in cols) {
                assertTrue("line $i: a span starts at $col, inside a character", Clusters.boundary(lines[i], col))
            }
        }
    }

    @Test
    fun `Hindi and Bangla in a text file are never cut inside a character`() {
        assertWhole("txt", "\u0928\u092E\u0938\u094D\u0924\u0947 \u0926\u0941\u0928\u093F\u092F\u093E, \u0995\u09C7\u09AE\u09A8 \u0986\u099B\u09C7\u09A8?")
    }

    @Test
    fun `a Hindi word is one span`() {
        // नमस्ते: न म स ् त े, three of its six units marks or joined.
        assertEquals(listOf(0), spanStarts("txt", "\u0928\u092E\u0938\u094D\u0924\u0947").single())
    }

    @Test
    fun `emoji and flags in code stay whole`() {
        assertWhole("kt", "val a = 1 // \uD83D\uDC4D\uD83C\uDFFD\nval b = \uD83C\uDDF5\uD83C\uDDED + \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67")
        assertWhole("txt", "\uD83D\uDC4D\uD83C\uDFFD!\uD83C\uDDF5\uD83C\uDDED\uD83C\uDDEF\uD83C\uDDF5")
    }

    @Test
    fun `Baybayin, Japanese and Korean stay whole`() {
        assertWhole("txt", "\u1703\u1712\u1708 \u304B\u3099 \uD55C\uAD6D\uC5B4 \u1100\u1161\u11A8")
    }
}
