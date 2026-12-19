package dev.niccc2007.filet.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwakeBetweenTest {
    private var time = 0L
    private var held = false
    private var taken = 0
    private val due = ArrayList<Pair<Long, () -> Unit>>()
    private val awake = AwakeBetween(
        acquire = { held = true; taken++; AutoCloseable { held = false } },
        now = { time },
        later = { ms, run -> due += (time + ms) to run },
    )

    private fun pass(ms: Long) {
        val end = time + ms
        while (true) {
            val next = due.filter { it.first <= end }.minByOrNull { it.first } ?: break
            due.remove(next)
            time = next.first
            next.second()
        }
        time = end
    }

    @Test
    fun `the phone stays awake while a PC reads its next file`() {
        awake.begin(300_000).close()
        pass(200_000)
        assertTrue(held)
        val second = awake.begin(300_000)
        pass(400_000)
        assertTrue("a file still arriving", held)
        second.close()
        pass(299_000)
        assertTrue(held)
        pass(2_000)
        assertFalse(held)
        assertEquals("one hold for all of it", 1, taken)
    }

    @Test
    fun `it sleeps again after the last one, and wakes for the next`() {
        awake.begin(30_000).close()
        pass(31_000)
        assertFalse(held)
        awake.begin(30_000).close()
        assertTrue(held)
        assertEquals(2, taken)
        pass(31_000)
        assertFalse(held)
    }

    @Test
    fun `a read that ends after a write doesn't cut the write's wait short`() {
        awake.begin(300_000).close()
        pass(10_000)
        awake.begin(30_000).close()
        pass(100_000)
        assertTrue(held)
        pass(200_000)
        assertFalse(held)
    }

    @Test
    fun `stopping the share lets go at once, unless a file is still moving`() {
        awake.begin(300_000).close()
        awake.stop()
        assertFalse(held)
        val last = awake.begin(300_000)
        awake.stop()
        assertTrue(held)
        last.close()
        last.close()
        pass(301_000)
        assertFalse(held)
    }
}
