package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a character starts and ends, in the scripts the editor broke. See [Clusters]. */
class ClustersTest {

    /** Every place a character starts in [s]. */
    private fun starts(s: String): List<Int> = (0..s.length).filter { Clusters.boundary(s, it) }

    @Test
    fun `a Hindi vowel sign stays with its consonant`() {
        val s = "\u0915\u093F\u0924\u093E\u092C" // किताब
        assertEquals(listOf(0, 2, 4, 5), starts(s))
        assertEquals(2, Clusters.end(s, 0))
    }

    @Test
    fun `a conjunct is one character, the virama and the consonant it joins with it`() {
        val hindi = "\u0915\u094D\u0937" // क्ष
        assertEquals(3, Clusters.end(hindi, 0))
        val bangla = "\u0995\u09CD\u09B7" // ক্ষ
        assertEquals(3, Clusters.end(bangla, 0))
        // Bangla's ya-phala: a virama and YA after a consonant.
        val jya = "\u099C\u09CD\u09AF\u09BE" // জ্যা
        assertEquals(4, Clusters.end(jya, 0))
    }

    @Test
    fun `Baybayin's kudlit belongs to its letter`() {
        val s = "\u1703\u1712\u1708" // ᜃᜒᜈ
        assertEquals(listOf(0, 2, 3), starts(s))
    }

    @Test
    fun `an emoji keeps its two halves, its skin tone and the ones joined to it`() {
        val thumb = "\uD83D\uDC4D\uD83C\uDFFD" // 👍🏽
        assertEquals(4, Clusters.end(thumb, 0))
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67" // 👨‍👩‍👧
        assertEquals(family.length, Clusters.end(family, 0))
        assertFalse(Clusters.boundary(family, 1))
    }

    @Test
    fun `regional indicators pair into flags`() {
        val s = "\uD83C\uDDF5\uD83C\uDDED\uD83C\uDDEF\uD83C\uDDF5" // 🇵🇭🇯🇵
        assertEquals(listOf(0, 4, 8), starts(s))
    }

    @Test
    fun `a line break is always a boundary, even after a joiner`() {
        val s = "a\u200D\nb"
        assertEquals(2, Clusters.end(s, 0))
        assertTrue(Clusters.boundary(s, 3))
    }

    @Test
    fun `plain text cuts anywhere, and an accent stays on its letter`() {
        assertEquals(listOf(0, 1, 2, 3), starts("abc"))
        assertEquals(2, Clusters.end("e\u0301x", 0))
        assertEquals(0, Clusters.start("e\u0301x", 1))
        assertEquals(2, Clusters.start("e\u0301x", 2))
    }

    @Test
    fun `start never goes below its floor`() {
        val s = "\u0915\u093F\u0915\u093F"
        assertEquals(2, Clusters.start(s, 3, floor = 2))
        assertEquals(2, Clusters.start(s, 3))
    }
}
