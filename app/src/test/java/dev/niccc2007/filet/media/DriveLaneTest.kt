package dev.niccc2007.filet.media

import dev.niccc2007.filet.media.DriveLane.Try
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalCoroutinesApi::class)
class DriveLaneTest {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test
    fun `a slow drive takes its own places and leaves one for another drive`() = runTest {
        val lane = DriveLane(perDrive = 2, total = 3)
        val under = ArrayList<String>()
        val slow = List(5) { i -> launch { lane.place("slow") { under += "slow$i"; awaitCancellation() } } }
        runCurrent()
        assertEquals(listOf("slow0", "slow1"), under)
        var done = false
        launch { lane.place("quick") { done = true } }
        runCurrent()
        assertTrue(done)
        // A row that left gives its place to the next one waiting.
        slow[0].cancelAndJoin()
        runCurrent()
        assertEquals("slow2", under.last())
        slow.forEach { it.cancel() }
    }

    @Test
    fun `a cancelled read keeps its place until it has let go`() = runBlocking {
        val lane = DriveLane(perDrive = 1, total = 1)
        val began = CountDownLatch(1)
        val letGo = CountDownLatch(1)
        val told = CountDownLatch(1)
        val over = AtomicBoolean(false)
        val row = launch(Dispatchers.Default) {
            lane.place("d") {
                DriveLane.untilLetGo(io, stop = { told.countDown() }) { began.countDown(); letGo.await(); over.set(true) }
            }
        }
        began.await()
        row.cancel()
        assertTrue("told to stop", told.await(5, TimeUnit.SECONDS))
        val sawItOver = CompletableDeferred<Boolean>()
        val next = launch(Dispatchers.Default) { lane.place("d") { sawItOver.complete(over.get()) } }
        Thread.sleep(150)
        assertFalse("the place is still taken", sawItOver.isCompleted)
        letGo.countDown()
        assertTrue(sawItOver.await())
        next.join()
        assertTrue(row.isCancelled)
    }

    @Test
    fun `a drive that failed is asked once more, and only once`() = runTest {
        var times = 0
        val end = DriveLane.ask<String>(quiet = {}) { times++; Try.DriveFailed }
        assertEquals(Try.DriveFailed, end)
        assertEquals(2, times)
        times = 0
        val made = DriveLane.ask(quiet = {}) { if (times++ == 0) Try.DriveFailed else Try.Made("p") }
        assertEquals(Try.Made("p"), made)
    }

    @Test
    fun `a file with no picture is not asked again`() = runTest {
        var times = 0
        assertEquals(Try.None, DriveLane.ask<String>(quiet = {}) { times++; Try.None })
        assertEquals(1, times)
        assertEquals(0L, currentTime)
    }

    @Test
    fun `giving way to playback is waited out and does not use up the second try`() = runTest {
        val film = CompletableDeferred<Unit>()
        val ends = ArrayDeque(listOf(Try.GaveWay, Try.GaveWay, Try.DriveFailed, Try.Made("p")))
        var waits = 0
        val job = launch { assertEquals(Try.Made("p"), DriveLane.ask(quiet = { if (++waits == 2) film.await() }) { ends.removeFirst() }) }
        testScheduler.advanceTimeBy(60_000)
        assertFalse("the film is still on", job.isCompleted)
        film.complete(Unit)
        job.join()
        assertTrue(ends.isEmpty())
    }
}
