package dev.niccc2007.filet.readers.word

import dev.niccc2007.filet.readers.word.WordSwap.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordSwapTest {
    private fun next(now: View, ready: Boolean = false, waited: Boolean = false, picked: Boolean = false, moved: Boolean = false, failed: Boolean = false) =
        WordSwap.next(now, ready, waited, picked, moved, failed)

    @Test fun `pages that come within the second are the first thing seen`() {
        assertEquals(View.WAIT, next(View.WAIT))
        assertEquals(View.PAGES, next(View.WAIT, ready = true))
        assertEquals(View.PAGES, next(View.WAIT, ready = true, waited = true))
    }

    @Test fun `slower pages find the text, and take its place only if nobody has begun to read`() {
        assertEquals(View.TEXT, next(View.WAIT, waited = true))
        assertEquals(View.TEXT, next(View.TEXT, waited = true))
        assertEquals(View.PAGES, next(View.TEXT, ready = true, waited = true))
        assertEquals(View.TEXT, next(View.TEXT, ready = true, waited = true, moved = true))
    }

    @Test fun `a view picked by hand stays`() {
        assertEquals(View.TEXT, next(View.TEXT, ready = true, waited = true, picked = true))
        assertEquals(View.PAGES, next(View.PAGES, waited = true, picked = true))
    }

    @Test fun `pages that fail leave the text`() {
        for (v in View.entries) assertEquals(View.TEXT, next(v, ready = true, picked = true, failed = true))
    }

    @Test fun `long files wait to be asked, by the phone's memory`() {
        assertFalse(WordSwap.heavy(20, totalMb = 3_700, freeMb = 1_200))
        assertTrue(WordSwap.heavy(98, totalMb = 3_700, freeMb = 2_500))
        assertFalse(WordSwap.heavy(98, totalMb = 7_600, freeMb = 3_000))
        assertTrue("little of it free", WordSwap.heavy(98, totalMb = 7_600, freeMb = 900))
        assertEquals(292, WordSwap.megabytes(20))
        assertEquals(689, WordSwap.megabytes(98))
    }

    @Test fun `the two views share a place by their letters`() {
        val letters = listOf(100, 300, 100, 500)
        assertEquals(0f, WordSwap.shareAt(letters, 0), 0f)
        assertEquals(0.4f, WordSwap.shareAt(letters, 2), 1e-6f)
        for (i in letters.indices) assertEquals(i, WordSwap.blockAt(letters, WordSwap.shareAt(letters, i) + 1e-4f))
        assertEquals(3, WordSwap.blockAt(letters, 1f))
        assertEquals(0, WordSwap.blockAt(emptyList(), 0.5f))
        assertEquals(0f, WordSwap.shareAt(emptyList(), 3), 0f)
    }
}
