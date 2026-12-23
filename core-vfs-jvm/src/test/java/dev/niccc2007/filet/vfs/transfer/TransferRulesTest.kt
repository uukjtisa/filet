package dev.niccc2007.filet.vfs.transfer

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.VfsException
import dev.niccc2007.filet.vfs.WriteResume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TransferRulesTest {

    // ── StallRule / StallWatch ──

    @Test
    fun `a transfer that moved within the minute has not stalled`() {
        assertFalse(StallRule.stalled(StallRule.Phase.MOVING, lastMoveAt = 0, now = 59_999))
        assertTrue(StallRule.stalled(StallRule.Phase.MOVING, lastMoveAt = 0, now = 60_000))
    }

    @Test
    fun `waiting for the answer gets longer than moving`() {
        assertFalse(StallRule.stalled(StallRule.Phase.ANSWER, lastMoveAt = 0, now = 90_000))
        assertTrue(StallRule.stalled(StallRule.Phase.ANSWER, lastMoveAt = 0, now = 120_000))
    }

    @Test
    fun `the watch cuts once, after a minute with nothing moving, and says why`() {
        var now = 0L
        var cuts = 0
        StallWatch(abort = { cuts++ }, clock = { now }, checkEveryMs = 3_600_000).use { w ->
            now = 30_000; w.moved()
            now = 89_999; w.check()
            assertEquals(0, cuts)
            now = 90_000; w.check()
            now = 200_000; w.check()
            assertEquals(1, cuts)
            assertTrue(w.stalled)
            assertTrue(w.why().message!!.contains("nothing moved"))
        }
    }

    @Test
    fun `bytes written through the watch keep it alive`() {
        var now = 0L
        var cuts = 0
        StallWatch(abort = { cuts++ }, clock = { now }, checkEveryMs = 3_600_000).use { w ->
            val out = w.watching(ByteArrayOutputStream())
            repeat(10) { now += 50_000; out.write(ByteArray(10)); w.check() }
            assertEquals(0, cuts)
        }
    }

    @Test
    fun `after the last byte the watch waits for the answer, not for bytes`() {
        var now = 0L
        var cuts = 0
        StallWatch(abort = { cuts++ }, clock = { now }, checkEveryMs = 3_600_000).use { w ->
            w.answering()
            now = 100_000; w.check()
            assertEquals(0, cuts)
            now = 120_000; w.check()
            assertEquals(1, cuts)
            assertTrue(w.why().message!!.contains("no answer"))
        }
    }

    // ── RetryRule ──

    private val p = VPath.of("dav", "/x/file.bin")

    @Test
    fun `a dropped connection is tried again, a refusal is not`() {
        assertTrue(RetryRule.transient(java.net.SocketException("Connection reset")))
        assertTrue(RetryRule.transient(java.net.SocketTimeoutException("Read timed out")))
        assertTrue(RetryRule.transient(StalledException("nothing moved")))
        assertTrue(RetryRule.transient(RestartTransfer("start again")))
        assertTrue(RetryRule.transient(java.io.IOException("unexpected end of stream on http://x")))
        assertFalse(RetryRule.transient(VfsException.AccessDenied(p)))
        assertFalse(RetryRule.transient(java.io.IOException("write failed: ENOSPC (No space left on device)")))
        assertFalse(RetryRule.transient(CancellationException("stopped")))
    }

    @Test
    fun `an HTTP code is retried when the server is busy, not when it refused`() {
        // 503 means try later. so try later
        assertTrue(RetryRule.transient(HttpStatusException(503, "busy")))
        assertTrue(RetryRule.transient(HttpStatusException(500, "oops")))
        assertTrue(RetryRule.transient(HttpStatusException(429, "slow down")))
        assertFalse(RetryRule.transient(HttpStatusException(413, "too large")))
        assertFalse(RetryRule.transient(HttpStatusException(403, "no")))
    }

    @Test
    fun `the cause chain is read, so a wrapped drop is still a drop`() {
        val wrapped = VfsException.Io(p, java.net.SocketException("Broken pipe"))
        assertTrue(RetryRule.transient(wrapped))
        val busy = VfsException.Io(p, HttpStatusException(502, "HTTP 502"))
        assertTrue(RetryRule.transient(busy))
    }

    @Test
    fun `waits grow and stop at the cap, and the last try gives up`() {
        val e = java.net.SocketException("Connection reset")
        assertEquals(RetryRule.Next.Again(1_000), RetryRule.next(1, e, tries = 10))
        assertEquals(RetryRule.Next.Again(2_000), RetryRule.next(2, e, tries = 10))
        assertEquals(RetryRule.Next.Again(4_000), RetryRule.next(3, e, tries = 10))
        assertEquals(RetryRule.Next.Again(15_000), RetryRule.next(9, e, tries = 10))
        assertEquals(RetryRule.Next.GiveUp, RetryRule.next(10, e, tries = 10))
        assertEquals(RetryRule.Next.GiveUp, RetryRule.next(1, VfsException.AccessDenied(p), tries = 10))
    }

    // ── WriteResume ──

    @Test
    fun `a resume key is 32 hex digits, and only such a key is trusted in a name`() {
        val k = WriteResume.newKey()
        assertTrue(WriteResume.validKey(k))
        assertFalse(WriteResume.validKey("../../etc"))
        assertFalse(WriteResume.validKey(k.uppercase()))
        assertFalse(WriteResume.validKey(k + "0"))
        assertFalse(WriteResume.validKey(null))
    }

    // ── cutOnCancel ──

    @Test
    fun `a cancel cuts a blocked call at once`() = runBlocking {
        val cut = CountDownLatch(1)
        val started = CountDownLatch(1)
        val job = async(Dispatchers.IO) {
            cutOnCancel({ cut.countDown() }) {
                started.countDown()
                // Stands in for a blocked socket read: only the cut frees it.
                if (!cut.await(10, TimeUnit.SECONDS)) error("never cut")
                throw java.net.SocketException("Socket closed")
            }
        }
        withContext(Dispatchers.IO) { started.await(5, TimeUnit.SECONDS) }
        job.cancel()
        assertTrue(withContext(Dispatchers.IO) { cut.await(5, TimeUnit.SECONDS) })
        // The cut made the blocked call throw; it comes out as the cancel it is.
        val e = runCatching { job.await() }.exceptionOrNull()
        assertTrue(e is CancellationException)
        assertTrue(job.isCancelled)
    }

    @Test
    fun `a block that ends by itself is never cut`() = runBlocking {
        var cuts = 0
        val r = withContext(Dispatchers.IO) { cutOnCancel({ cuts++ }) { 42 } }
        assertEquals(42, r)
        assertEquals(0, cuts)
    }

    // ── SlowRule / RateWindow ──

    @Test
    fun `nothing is called slow before the grace or a full window`() {
        assertFalse(SlowRule.tooSlow(sinceStartMs = 19_999, recentBytes = 0, recentMs = 19_999, left = 10_000_000, bestBps = 0))
        assertFalse(SlowRule.tooSlow(sinceStartMs = 30_000, recentBytes = 0, recentMs = 10_000, left = 10_000_000, bestBps = 0))
        assertTrue(SlowRule.tooSlow(sinceStartMs = 30_000, recentBytes = 0, recentMs = 20_000, left = 10_000_000, bestBps = 0))
    }

    @Test
    fun `a crawl under the floor is slow, a working rate is not`() {
        // 2 KB/s, what the 0x0.st piece moved at.
        assertTrue(SlowRule.tooSlow(30_000, recentBytes = 40_960, recentMs = 20_000, left = 150_000_000, bestBps = 0))
        // 200 KB/s with nothing better seen: a slow phone connection, kept.
        assertFalse(SlowRule.tooSlow(30_000, recentBytes = 4_096_000, recentMs = 20_000, left = 150_000_000, bestBps = 0))
    }

    @Test
    fun `a host far behind the best this send has seen is slow`() {
        // 200 KB/s against 3 MB/s seen on another host: left. Against 1 MB/s: kept.
        assertTrue(SlowRule.tooSlow(30_000, 4_096_000, 20_000, left = 150_000_000, bestBps = 3L * 1024 * 1024))
        assertFalse(SlowRule.tooSlow(30_000, 4_096_000, 20_000, left = 150_000_000, bestBps = 1024L * 1024))
    }

    @Test
    fun `a piece nearly done is let finish however slow`() {
        // 8 KB/s with 800 KB left: under two minutes to go.
        assertFalse(SlowRule.tooSlow(30_000, recentBytes = 163_840, recentMs = 20_000, left = 800_000, bestBps = 0))
        assertTrue(SlowRule.tooSlow(30_000, recentBytes = 163_840, recentMs = 20_000, left = 8_000_000, bestBps = 0))
    }

    @Test
    fun `the window measures only its last stretch`() {
        val w = RateWindow(windowMs = 20_000)
        // A burst into the phone's own buffer at first, then a trickle.
        w.add(0, 0); w.add(3_000, 4_000_000); w.add(6_000, 4_000_000)
        for (t in 9_000L..45_000L step 3_000) w.add(t, 4_000_000 + (t - 6_000) * 2)
        assertTrue(w.spanMs() >= 20_000)
        // 2 bytes a millisecond across the last 21 s; the burst is out of the window.
        assertEquals(2_000L, w.bps())
    }

    @Test
    fun `rates read as words`() {
        assertEquals("512 B/s", SlowRule.rate(512))
        assertEquals("2 KB/s", SlowRule.rate(2048))
        assertEquals("3.0 MB/s", SlowRule.rate(3L * 1024 * 1024))
    }
}
