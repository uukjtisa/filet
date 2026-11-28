package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.transfer.HttpStatusException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** How a send's pieces go up: retried on a drop, moved on at a refusal, ended by a cancel. */
class PortalUploadTest {

    private val bytes = ByteArray(20_000) { it.toByte() }
    private val item = PortalItem("a.bin", VPath.of("local", "/a.bin"), bytes.size.toLong(), "/a.bin")
    private val part = PlanPart(0, 0, bytes.size.toLong(), listOf(PortalHost.LITTERBOX, PortalHost.X0AT))

    private fun send(
        onBytes: (Long) -> Unit = {},
        upload: suspend (PortalHost, Long, Long, () -> Unit, (java.io.OutputStream) -> Unit) -> String,
    ) = PortalUpload(
        key = PortalCrypto.newKey(),
        keepFor = 3_600_000,
        items = listOf(item),
        plan = listOf(part),
        open = { _, offset -> ByteArrayInputStream(bytes, offset.toInt(), bytes.size - offset.toInt()) },
        onState = { _, _, _ -> },
        onBytes = { _, done, _ -> onBytes(done) },
        upload = upload,
    )

    private fun drain(body: (java.io.OutputStream) -> Unit): Int = ByteArrayOutputStream().also(body).size()

    @Test
    fun `a dropped connection is tried again on the same host`() = runBlocking {
        val asked = ArrayList<PortalHost>()
        var counts = ArrayList<Long>()
        val r = send(onBytes = { counts += it }) { host, _, _, _, body ->
            asked += host
            drain(body)
            if (asked.size == 1) throw java.net.SocketException("Connection reset")
            "https://${host.name}/x"
        }.run()
        assertEquals(listOf(PortalHost.LITTERBOX, PortalHost.LITTERBOX), asked)
        assertTrue(r.failed.isEmpty())
        assertEquals(setOf(PortalHost.LITTERBOX), r.used[0])
        // The count went back to the start of the piece before the second try.
        assertTrue(counts.contains(0L))
        assertEquals(bytes.size.toLong(), counts.last())
    }

    @Test
    fun `a refusal goes on to the next host at once`() = runBlocking {
        val asked = ArrayList<PortalHost>()
        val r = send { host, _, _, _, body ->
            asked += host
            drain(body)
            if (host == PortalHost.LITTERBOX) throw HttpStatusException(413, "too large")
            "https://${host.name}/x"
        }.run()
        assertEquals(listOf(PortalHost.LITTERBOX, PortalHost.X0AT), asked)
        assertEquals(setOf(PortalHost.X0AT), r.used[0])
        assertEquals(1, r.refused[PortalHost.LITTERBOX])
    }

    @Test
    fun `a host that keeps dropping is given up after its tries, and the file fails only when every host has`() = runBlocking {
        var tries = 0
        val r = send { _, _, _, _, body ->
            tries++
            drain(body)
            throw java.net.SocketTimeoutException("timeout")
        }.run()
        assertEquals(PortalUpload.HOST_TRIES * 2, tries)
        assertEquals(setOf(0), r.failed)
    }

    @Test
    fun `a cancel ends the send instead of moving on to the next host`() = runBlocking {
        val asked = ArrayList<PortalHost>()
        lateinit var job: kotlinx.coroutines.Deferred<PortalUpload.Result>
        job = async(Dispatchers.Default) {
            send { host, _, _, _, body ->
                asked += host
                drain(body)
                job.cancel()
                // What a cut connection throws.
                throw java.net.SocketException("Socket closed")
            }.run()
        }
        try {
            job.await()
            fail("the send should have been stopped")
        } catch (_: kotlinx.coroutines.CancellationException) {
        }
        assertEquals(listOf(PortalHost.LITTERBOX), asked)
    }

    @Test
    fun `out of Scatter, no piece is bigger than the cap`() {
        val plan = PortalPlan.plan(listOf(900L * 1024 * 1024), PortalHost.entries.toList(), scatter = false)
        assertTrue(plan.size >= 4)
        assertTrue(plan.all { it.length <= PortalPlan.MAX_PIECE })
        assertEquals(900L * 1024 * 1024, plan.sumOf { it.length })
    }
}
