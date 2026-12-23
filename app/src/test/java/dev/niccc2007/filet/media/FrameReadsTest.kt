package dev.niccc2007.filet.media

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class FrameReadsTest {
    private val reads = FrameReads()

    /** A read under way until [end] is counted down. */
    private fun readUntil(end: CountDownLatch): Thread {
        val began = CountDownLatch(1)
        return thread { reads.reading { began.countDown(); end.await() } }.also { began.await() }
    }

    @Test
    fun `with nothing being read, playing starts at once`() = runTest {
        reads.done()
        assertEquals(0L, currentTime)
    }

    @Test
    fun `a read that ended, even by failing, is not waited for`() = runTest {
        reads.reading { }
        // not a video. never was
        runCatching { reads.reading { error("not a video") } }
        reads.done()
        assertEquals(0L, currentTime)
    }

    @Test
    fun `playing waits for the last read, and no longer than it takes`() = runTest {
        val first = CountDownLatch(1)
        val second = CountDownLatch(1)
        val a = readUntil(first)
        val b = readUntil(second)
        var started = false
        val play = launch { reads.done(); started = true }
        runCurrent()
        first.countDown()
        a.join()
        runCurrent()
        assertFalse("one is still being read", started)
        second.countDown()
        b.join()
        runCurrent()
        assertTrue(started)
        assertEquals(0L, currentTime)
        play.join()
    }

    @Test
    fun `a read that does not end holds playing back for the limit only`() = runTest {
        val never = CountDownLatch(1)
        val t = readUntil(never)
        reads.done()
        assertEquals(FrameReads.MOST_MS, currentTime)
        never.countDown()
        t.join()
    }
}
