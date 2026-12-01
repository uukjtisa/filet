package dev.niccc2007.filet.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cutting, marking and measuring text between characters, never inside one. */
class ClusterCutsTest {

    private val hindi = "हिंदी" // ह ि ं द ी: two characters, five units
    private val thumb = "👍🏽" // four units, one character

    @Test fun a_span_inside_a_character_grows_to_all_of_it() {
        assertEquals(0..2, Clusters.snap(hindi, 0..0))
        assertEquals(3..4, Clusters.snap(hindi, 4..4))
        assertEquals(0..3, Clusters.snap(thumb, 1..1))
        assertEquals(0..2, Clusters.snap("abc", 0..2))
        assertTrue(Clusters.snap(hindi, IntRange.EMPTY).isEmpty())
    }

    @Test fun take_keeps_whole_characters() {
        assertEquals("हिं", Clusters.take(hindi, 4))
        assertEquals("", Clusters.take(hindi, 2))
        assertEquals(hindi, Clusters.take(hindi, 5))
        assertEquals("a", Clusters.take("a$thumb", 3))
        assertEquals("ab", Clusters.take("abc", 2))
    }

    @Test fun take_last_keeps_whole_characters() {
        assertEquals("दी", Clusters.takeLast(hindi, 3))
        assertEquals("", Clusters.takeLast(thumb, 2))
        assertEquals("bc", Clusters.takeLast("abc", 2))
    }

    @Test fun an_ellipsis_counts_in_the_limit() {
        assertEquals("abcdefgh…", Clusters.ellipsize("abcdefghijk", 9))
        assertEquals("short", Clusters.ellipsize("short", 9))
        assertEquals("हिं…", Clusters.ellipsize(hindi + hindi, 5))
    }

    @Test fun take_bytes_counts_utf8_bytes() {
        // Each Devanagari unit is three bytes: the first syllable is nine.
        assertEquals("हिं", Clusters.takeBytes(hindi, 12))
        assertEquals("", Clusters.takeBytes(hindi, 8))
        assertEquals("abc", Clusters.takeBytes("abcdef", 3))
        assertEquals("", Clusters.takeBytes(thumb, 7))
        assertEquals(thumb, Clusters.takeBytes(thumb, 8))
    }

    @Test fun the_first_character_whole() {
        assertEquals("हिं", Clusters.first(hindi))
        assertEquals(thumb, Clusters.first(thumb + "x"))
        assertEquals("", Clusters.first(""))
    }

    @Test fun a_mark_is_part_of_its_word() {
        assertTrue((0 until hindi.length).all { Clusters.inWord(hindi, it) })
        assertFalse(Clusters.inWord("a b", 1))
        assertFalse(Clusters.inWord(thumb, 0))
        // A letter outside the basic plane, both halves.
        val deseret = "𐐀"
        assertTrue(Clusters.inWord(deseret, 0) && Clusters.inWord(deseret, 1))
    }

    @Test fun joined_scripts_are_told_apart() {
        assertTrue(Clusters.joins("ملف.pdf"))
        assertTrue(Clusters.joins("ܫܠܡܐ"))
        assertFalse(Clusters.joins(hindi))
        assertFalse(Clusters.joins("Résumé 中文"))
    }
}
