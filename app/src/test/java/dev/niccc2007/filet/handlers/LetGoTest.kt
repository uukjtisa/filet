package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.media.FrameReads
import dev.niccc2007.filet.stream.CarefulReads
import dev.niccc2007.filet.stream.RangeReads
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class LetGoTest {
    private val frames = FrameReads()

    @Test
    fun `a preview closed while its drive is silent does not hold up whoever closes it`() {
        val never = CountDownLatch(1)
        val asked = CountDownLatch(1)
        val careful = CarefulReads(totalMs = 0L)
        val blocks = careful.over(1_000_000, RangeReads(1_000_000) { asked.countDown(); never.await(); throw IOException() })
        // As a player opening the file: letting go of it waits until its read is over.
        val opened = CountDownLatch(1)
        thread { runCatching { blocks.read(0, ByteArray(10), 10) }; opened.countDown() }
        assertTrue(asked.await(5, TimeUnit.SECONDS))

        val released = CountDownLatch(1)
        // Whose thread waits, and not for how long: a clock here failed whenever the PC was busy.
        val closer = Thread.currentThread()
        var waited: Thread? = null
        LetGo(frames).later(careful::cancel) { waited = Thread.currentThread(); opened.await(); released.countDown() }
        assertTrue("let go long before the drive's own limit of 8 s", released.await(3, TimeUnit.SECONDS))
        assertTrue("the closing itself waited", waited !== closer)
        blocks.close()
    }

    @Test
    fun `a player about to start waits for the preview's decoder, from the moment it was closed`() = runTest {
        val work = ArrayList<Runnable>()
        LetGo(frames) { work += it }.later({}, {})
        frames.done()
        assertEquals("not released yet", FrameReads.MOST_MS, currentTime)
        work.single().run()
        val then = currentTime
        frames.done()
        assertEquals(then, currentTime)
    }

    @Test
    fun `a release that fails still counts as over`() = runTest {
        LetGo(frames) { it.run() }.later({ error("already stopped") }, { error("already gone") })
        frames.done()
        assertEquals(0L, currentTime)
    }
}
