package dev.niccc2007.filet.settings

import dev.niccc2007.filet.data.Kept
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RememberedWordsTest {

    @Test
    fun `one file is singular`() {
        assertEquals("1 file", RememberedWords.files(1))
        assertEquals("12 files", RememberedWords.files(12))
    }

    @Test
    fun `the line says how many and how much`() {
        assertEquals("3 files · 2.1 KB", RememberedWords.line(Kept(3, 2150), "2.1 KB"))
    }

    @Test
    fun `a row with nothing kept is not shown`() {
        assertFalse(RememberedWords.shown(Kept(0, 0)))
        assertTrue(RememberedWords.shown(Kept(1, 10)))
    }

    @Test
    fun `each row names what is lost and says a Locker's is left`() {
        for (r in Remembered.entries) {
            assertTrue(r.loses.contains("for good"))
            assertTrue(r.kept.contains("Locker"))
        }
        assertEquals(2, Remembered.entries.size)
    }
}
