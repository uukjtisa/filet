package dev.niccc2007.filet.readers.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WrongWayTest {
    @Test fun `it speaks at the third try, once`() {
        val w = WrongWay()
        assertEquals(listOf(false, false, true, false, false, false, false), listOf(-1, -1, -1, -1, -1, -1, -1).map(w::tried))
    }

    @Test fun `one proper turn and it keeps quiet for good`() {
        val w = WrongWay()
        w.tried(-1); w.tried(-1)
        assertFalse(w.tried(1))
        assertTrue(List(9) { w.tried(-1) }.none { it })
        assertFalse("a tap in the middle is no try", WrongWay().run { tried(-1); tried(-1); tried(0) })
    }

    @Test fun `languages bound on the right are named, and no other`() {
        assertEquals("Arabic", WrongWay.language("ar"))
        assertEquals("Arabic", WrongWay.language("ar-EG"))
        assertEquals("Hebrew", WrongWay.language("he"))
        assertEquals("Persian", WrongWay.language("fa_IR"))
        assertEquals("Urdu", WrongWay.language("ur"))
        assertEquals("Japanese", WrongWay.language("ja"))
        assertEquals("Chinese", WrongWay.language("zh-Hant-TW"))
        for (other in listOf("", "en", "fil", "x", "not a code")) assertNull(other, WrongWay.language(other))
        assertTrue(WrongWay.lines("Urdu").all { "Urdu" in it })
        assertTrue(WrongWay.lines(null).all { "null" !in it && "book" in it })
        assertEquals(WrongWay.lines("Urdu").size, WrongWay.lines(null).size)
    }

    @Test fun `every line is seen before one comes again`() {
        var seen = emptySet<Int>()
        repeat(4) { round ->
            val shown = List(3) { val (i, now) = WrongWay.next(seen, 3) { l -> l[round % l.size] }; seen = now; i }
            assertEquals("round $round", setOf(0, 1, 2), shown.toSet())
        }
        assertEquals("a line since taken away is no trouble", 0, WrongWay.next(setOf(1, 7), 2) { it.first() }.first)
    }
}
