package dev.niccc2007.filet.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicNamesTest {

    @Test
    fun `case, spaces and punctuation do not make two names`() {
        val one = MusicNames.key("Arctic Monkeys")
        assertEquals(one, MusicNames.key("ARCTIC MONKEYS"))
        assertEquals(one, MusicNames.key("arctic monkeys"))
        assertEquals(one, MusicNames.key("  Arctic-Monkeys! "))
        assertEquals(MusicNames.key("Chase Atlantic"), MusicNames.key("ChaseAtlantic"))
    }

    @Test
    fun `a leading The and ampersand against and are the same name`() {
        assertEquals(MusicNames.key("The Beatles"), MusicNames.key("Beatles"))
        assertEquals(MusicNames.key("Simon & Garfunkel"), MusicNames.key("Simon and Garfunkel"))
        assertEquals(MusicNames.key("Simon & Garfunkel"), MusicNames.key("Simon&Garfunkel"))
        // A "the" in the middle is part of the name.
        assertNotEquals(MusicNames.key("Tyler, The Creator"), MusicNames.key("Tyler Creator"))
        // "The The" keeps one "the"; "The" alone is a name, not nothing.
        assertEquals("the", MusicNames.key("The The"))
        assertEquals("the", MusicNames.key("The"))
    }

    @Test
    fun `nearly the same is not the same`() {
        // Accents and spelling are left apart: a merge rewrites files, a miss only leaves two cards.
        assertNotEquals(MusicNames.key("Beyoncé"), MusicNames.key("Beyonce"))
        assertNotEquals(MusicNames.key("Colour"), MusicNames.key("Color"))
        assertNotEquals(MusicNames.key("Blink-182"), MusicNames.key("Blink 183"))
    }

    @Test
    fun `styled and full-width letters are the plain letters they are drawn from`() {
        // Mathematical sans-serif italic "Chase": two UTF-16 units a letter.
        val styled = "𝘊𝘩𝘢𝘴𝘦"
        assertEquals("chase", MusicNames.key(styled))
        assertEquals(MusicNames.key("Chase - (Slowed)"), MusicNames.key("$styled - (Slowed)"))
        // Full-width "Chase".
        assertEquals("chase", MusicNames.key("Ｃｈａｓｅ"))
        // Two different styled names stay two: before, both folded to "".
        assertNotEquals(MusicNames.key(styled), MusicNames.key("𝘈𝘣𝘤"))
    }

    @Test
    fun `a name of symbols only is its own name, never the empty key`() {
        assertEquals("🔥", MusicNames.key(" 🔥 "))
        assertNotEquals(MusicNames.key("🔥"), MusicNames.key("💀"))
        assertEquals("!!!", MusicNames.key("!!!"))
    }

    @Test
    fun `blank and the index's stand-in are no name`() {
        assertTrue(MusicNames.missing(null))
        assertTrue(MusicNames.missing(""))
        assertTrue(MusicNames.missing("  "))
        assertTrue(MusicNames.missing("<unknown>"))
        assertFalse(MusicNames.missing("Unknown"))
    }

    @Test
    fun `the spelling most files use is kept`() {
        val pick = MusicNames.pick(mapOf("Arctic Monkeys" to 9, "ARCTIC MONKEYS" to 2, "arctic monkeys" to 1))
        pick as MusicNames.Pick.Kept
        assertEquals("Arctic Monkeys", pick.text)
        assertEquals(listOf(9, 2, 1), pick.all.map { it.files })
    }

    @Test
    fun `an even split is left to a person`() {
        val pick = MusicNames.pick(mapOf("Chase Atlantic" to 4, "ChaseAtlantic" to 4, "chase atlantic" to 1))
        pick as MusicNames.Pick.Tie
        assertEquals(setOf("Chase Atlantic", "ChaseAtlantic"), pick.leaders.toSet())
        assertEquals(3, pick.all.size)
        assertEquals(MusicNames.Pick.None, MusicNames.pick(emptyMap()))
        assertEquals(MusicNames.Pick.None, MusicNames.pick(mapOf("x" to 0)))
    }

    @Test
    fun `a name shown before any clean-up is the most used, mixed case among equals`() {
        assertEquals("Arctic Monkeys", MusicNames.shown(listOf("ARCTIC MONKEYS", "Arctic Monkeys")))
        assertEquals("ARCTIC MONKEYS", MusicNames.shown(listOf("ARCTIC MONKEYS", "ARCTIC MONKEYS", "Arctic Monkeys")))
        assertEquals("Arctic Monkeys", MusicNames.shown(listOf(" Arctic Monkeys ", "arctic monkeys")))
        assertEquals("", MusicNames.shown(emptyList()))
    }

    @Test
    fun `sorting files The Beatles under B`() {
        val names = listOf("The Beatles", "Adele", "Coldplay").sortedBy(MusicNames::sortKey)
        assertEquals(listOf("Adele", "The Beatles", "Coldplay"), names)
    }
}
