package dev.niccc2007.filet.transfer

import dev.niccc2007.filet.jobs.Job
import dev.niccc2007.filet.jobs.JobState
import dev.niccc2007.filet.nearby.FetchResume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferKeepTest {

    // ── TransferHolds ──

    @Test
    fun `the first hold takes the locks and the last lets them go`() {
        val h = TransferHolds()
        val (a, first) = h.add(jobId = 1, shown = true)
        assertTrue(first.first)
        val (b, second) = h.add(jobId = 2, shown = false)
        assertFalse(second.first)
        assertFalse(h.remove(a)!!.last)
        assertTrue(h.remove(b)!!.last)
    }

    @Test
    fun `letting go twice is harmless and does not let go of another hold`() {
        val h = TransferHolds()
        val (a, _) = h.add(1, true)
        h.add(2, true)
        h.remove(a)
        assertNull(h.remove(a))
        assertEquals(1, h.size)
    }

    @Test
    fun `only shown holds are in the notification, and a hidden one keeps the phone awake alone`() {
        val h = TransferHolds()
        val (a, _) = h.add(7, shown = true)
        h.add(-1, shown = false)
        assertEquals(listOf(7L), h.shownJobs())
        assertEquals(0, h.shownWithoutJob())
        val change = h.remove(a)!!
        assertFalse(change.last)
        assertFalse(change.anyShown)
    }

    // ── TransferNote ──

    private fun job(id: Long, title: String, progress: Float? = null, done: Long? = null, total: Long? = null, state: JobState = JobState.RUNNING) =
        Job(id = id, title = title, state = state, progress = progress, detail = "", cancellable = true, doneBytes = done, totalBytes = total)

    @Test
    fun `one transfer shows its own title, percent and a Cancel for it`() {
        val n = TransferNote.of(listOf(job(1, "Copying 3 item(s)", progress = 0.42f)), listOf(1), 0)
        assertEquals("Copying 3 item(s)", n.title)
        assertEquals(42, n.percent)
        assertEquals(listOf(1L), n.cancels)
        assertEquals("Cancel", n.cancelLabel)
    }

    @Test
    fun `several show one total bar when every one knows its size, and Cancel all`() {
        val jobs = listOf(job(1, "Sending a.mkv", done = 100, total = 400), job(2, "Receiving b.zip", done = 100, total = 100))
        val n = TransferNote.of(jobs, listOf(1, 2), 0)
        assertEquals("2 running", n.title)
        assertEquals(40, n.percent)
        assertEquals("Cancel all", n.cancelLabel)
        assertTrue(n.text.contains("Sending a.mkv and 1 more"))
    }

    @Test
    fun `a size nobody knows gives an honest bar with no number`() {
        val jobs = listOf(job(1, "a", done = 100, total = 400), job(2, "b"))
        assertNull(TransferNote.of(jobs, listOf(1, 2), 0).percent)
    }

    @Test
    fun `a finished row drops out, and with none left the note says what is still moving`() {
        val n = TransferNote.of(listOf(job(1, "done", state = JobState.DONE)), listOf(1), untracked = 1)
        assertEquals("Sending a file", n.title)
        assertTrue(n.cancels.isEmpty())
    }

    // ── FetchResume ──

    @Test
    fun `a stretch that starts where the file stands is appended`() {
        assertEquals(FetchResume.Start.APPEND, FetchResume.of(500, 206, "bytes 500-999/1000"))
    }

    @Test
    fun `a whole file back means starting over, and a wrong stretch means asking again`() {
        assertEquals(FetchResume.Start.FROM_ZERO, FetchResume.of(500, 200, null))
        assertEquals(FetchResume.Start.RESTART, FetchResume.of(500, 206, "bytes 0-999/1000"))
        assertEquals(FetchResume.Start.RESTART, FetchResume.of(500, 206, null))
        assertEquals(FetchResume.Start.RESTART, FetchResume.of(1000, 416, "bytes */1000"))
    }

    @Test
    fun `a refusal is a failure`() {
        assertEquals(FetchResume.Start.FAIL, FetchResume.of(0, 410, null))
        assertEquals(FetchResume.Start.FAIL, FetchResume.of(500, 403, null))
    }

    @Test
    fun `the start of a Content-Range is read, and nonsense is not`() {
        assertEquals(500L, FetchResume.startOf("bytes 500-999/1000"))
        assertNull(FetchResume.startOf("bytes */1000"))
        assertNull(FetchResume.startOf(null))
    }

    // ── Wi-Fi only for work over the network ──

    @Test
    fun `a local job keeps the phone awake without taking Wi-Fi`() {
        val h = TransferHolds()
        val (a, c) = h.add(jobId = 1, shown = true, wifi = false)
        assertTrue(c.first)
        assertFalse(c.wifiFirst)
        val r = h.remove(a)!!
        assertTrue(r.last)
        assertFalse(r.wifiLast)
    }

    @Test
    fun `Wi-Fi is held from the first network hold to the last, apart from the wake lock`() {
        val h = TransferHolds()
        val (local, _) = h.add(1, true, wifi = false)
        val (net, c) = h.add(2, true, wifi = true)
        assertFalse(c.first)
        assertTrue(c.wifiFirst)
        val (net2, c2) = h.add(3, true, wifi = true)
        assertFalse(c2.wifiFirst)
        assertFalse(h.remove(net)!!.wifiLast)
        val r = h.remove(net2)!!
        assertTrue(r.wifiLast)
        assertFalse(r.last)
        assertTrue(h.remove(local)!!.last)
    }

    @Test
    fun `a copy over the network shows once, though it holds twice`() {
        // The ledger's hold and the copy's own Wi-Fi hold carry the same row.
        val h = TransferHolds()
        h.add(7, true, wifi = false)
        h.add(7, true, wifi = true)
        assertEquals(listOf(7L), h.shownJobs())
    }
}
