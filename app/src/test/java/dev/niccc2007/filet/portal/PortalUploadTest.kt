package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.transfer.HttpStatusException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
        onState: (String) -> Unit = {},
        plan: List<PlanPart> = listOf(part),
        items: List<PortalItem> = listOf(item),
        clock: () -> Long = { System.nanoTime() / 1_000_000 },
        budget: Long = 1L shl 30,
        // No name lookups in a test: the other hosts are found only where a test says so.
        othersResolve: (PortalHost) -> Boolean = { false },
        upload: suspend (PortalHost, Long, () -> Unit, (java.io.OutputStream) -> Unit) -> String,
    ) = PortalUpload(
        key = PortalCrypto.newKey(),
        items = items,
        plan = plan,
        open = { _, offset -> ByteArrayInputStream(bytes, offset.toInt(), bytes.size - offset.toInt()) },
        onProgress = { p ->
            onBytes(p.done)
            // The line and, apart from it, why the host before was left (FileGoing.why).
            p.going.values.forEach { onState(if (it.why.isEmpty()) it.line else "${it.line} | ${it.why}") }
        },
        upload = upload,
        clock = clock,
        // Every byte reported, so a test sees each step of the count.
        showEvery = 1,
        lastResort = setOf(PortalHost.UGUU),
        budget = budget,
        othersResolve = othersResolve,
    )

    private fun drain(body: (java.io.OutputStream) -> Unit): Int = ByteArrayOutputStream().also(body).size()

    @Test
    fun `a dropped connection is tried again on the same host`() = runBlocking {
        val asked = ArrayList<PortalHost>()
        var counts = ArrayList<Long>()
        val r = send(onBytes = { counts += it }) { host, _, _, body ->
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
        val r = send { host, _, _, body ->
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
        val r = send { _, _, _, body ->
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
            send { host, _, _, body ->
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

    // ── a host too slow to wait for ──

    @Test
    fun `a host that takes nothing for a while is left for the next host, which takes the piece`() = runTest {
        val asked = ArrayList<PortalHost>()
        val said = ArrayList<String>()
        val r = send(onState = { said += it }, clock = { testScheduler.currentTime }) { host, _, _, body ->
            asked += host
            // Litterbox holds the piece and moves nothing; x0.at takes it at once.
            if (host == PortalHost.LITTERBOX) delay(30 * 60_000L)
            drain(body)
            "https://${host.name}/x"
        }.run()
        assertEquals(listOf(PortalHost.LITTERBOX, PortalHost.X0AT), asked)
        assertEquals(setOf(PortalHost.X0AT), r.used[0])
        assertTrue(r.failed.isEmpty())
        // Tried last for the rest of the send, as a host that refused twice is.
        assertEquals(PortalPlan.GIVE_UP, r.refused[PortalHost.LITTERBOX])
        // Left within a minute, not after the half hour it would have held the piece.
        assertTrue("left after ${testScheduler.currentTime} ms", testScheduler.currentTime < 60_000)
        assertTrue(said.toString(), said.any { "x0.at" in it && "Litterbox was too slow" in it })
    }

    // ── many at once ──

    private fun many(n: Int, size: Int = 1_000) = (0 until n).map { PortalItem("f$it.bin", VPath.of("local", "/f$it.bin"), size.toLong(), "/f$it.bin") }

    private val roomy = listOf(PortalHost.X0AT, PortalHost.ZERO_X0, PortalHost.TMPFILELINK, PortalHost.LITTERBOX, PortalHost.POMF)

    @Test
    fun `every piece of a small send goes at once`() = runBlocking {
        val items = many(10)
        // Room for twelve over three hosts, four each.
        val plan = items.indices.map { PlanPart(it, 0, 1_000, roomy.take(3)) }
        val inFlight = java.util.concurrent.atomic.AtomicInteger()
        var most = 0
        val r = send(plan = plan, items = items) { host, _, _, body ->
            most = maxOf(most, inFlight.incrementAndGet())
            // Each waits long enough for the others to start beside it.
            delay(200)
            drain(body)
            inFlight.decrementAndGet()
            "https://${host.name}/x"
        }.run()
        assertEquals(10, most)
        assertTrue(r.failed.isEmpty())
        assertEquals(10, r.parts.size)
    }

    @Test
    fun `a larger send keeps the limit going and never more`() = runBlocking {
        val items = many(PortalUpload.AT_ONCE * 3)
        val plan = items.indices.map { PlanPart(it, 0, 1_000, roomy) }
        val inFlight = java.util.concurrent.atomic.AtomicInteger()
        val most = java.util.concurrent.atomic.AtomicInteger()
        val onHost = java.util.concurrent.ConcurrentHashMap<PortalHost, java.util.concurrent.atomic.AtomicInteger>()
        val mostOnOne = java.util.concurrent.atomic.AtomicInteger()
        val r = kotlinx.coroutines.withContext(Dispatchers.IO) {
            send(plan = plan, items = items) { host, _, _, body ->
                most.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
                val mine = onHost.getOrPut(host) { java.util.concurrent.atomic.AtomicInteger() }
                mostOnOne.accumulateAndGet(mine.incrementAndGet(), ::maxOf)
                delay(50)
                drain(body)
                mine.decrementAndGet()
                inFlight.decrementAndGet()
                "https://${host.name}/x"
            }.run()
        }
        assertEquals(PortalUpload.AT_ONCE, most.get())
        assertEquals(PortalUpload.PER_HOST, mostOnOne.get())
        assertEquals(items.size, r.parts.size)
    }

    @Test
    fun `one host takes only its share at once, the rest wait for it`() = runBlocking {
        val items = many(12)
        val plan = items.indices.map { PlanPart(it, 0, 1_000, listOf(PortalHost.X0AT)) }
        val inFlight = java.util.concurrent.atomic.AtomicInteger()
        val most = java.util.concurrent.atomic.AtomicInteger()
        val r = kotlinx.coroutines.withContext(Dispatchers.IO) {
            send(plan = plan, items = items) { host, _, _, body ->
                most.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
                delay(50)
                drain(body)
                inFlight.decrementAndGet()
                "https://${host.name}/x"
            }.run()
        }
        assertEquals(PortalUpload.PER_HOST, most.get())
        assertEquals(12, r.parts.size)
    }

    @Test
    fun `a few hours' host is never taken for room, only when the others are tried`() = runBlocking {
        val items = many(8)
        val plan = items.indices.map { PlanPart(it, 0, 1_000, listOf(PortalHost.X0AT, PortalHost.UGUU)) }
        val asked = java.util.Collections.synchronizedList(ArrayList<PortalHost>())
        val r = send(plan = plan, items = items) { host, _, _, body ->
            asked += host
            delay(20)
            drain(body)
            "https://${host.name}/x"
        }.run()
        assertTrue(asked.toString(), PortalHost.UGUU !in asked)
        assertEquals(8, r.parts.size)
    }

    @Test
    fun `a host that refuses is left for the rest of the send, its pieces straight to the next`() = runBlocking {
        val items = many(12)
        val plan = items.indices.map { PlanPart(it, 0, 1_000, listOf(PortalHost.LITTERBOX, PortalHost.X0AT)) }
        val asked = java.util.Collections.synchronizedList(ArrayList<PortalHost>())
        val said = java.util.Collections.synchronizedList(ArrayList<String>())
        val r = send(plan = plan, items = items, onState = { said += it }) { host, _, _, body ->
            asked += host
            delay(20)
            drain(body)
            if (host == PortalHost.LITTERBOX) throw HttpStatusException(403, "Forbidden")
            "https://${host.name}/x"
        }.run()
        // Only the pieces that had already started there: none after the first refusal, none twice.
        assertTrue(asked.toString(), asked.count { it == PortalHost.LITTERBOX } <= PortalUpload.PER_HOST)
        assertTrue(r.failed.isEmpty())
        assertTrue(r.used.values.all { it == setOf(PortalHost.X0AT) })
        assertTrue(said.toString(), said.any { "Litterbox refused (403)" in it })
        // Handed back, so the next send tries it last (HostTest.afterSend).
        assertEquals(mapOf(PortalHost.LITTERBOX to "Refused a send (403)"), r.benched)
    }

    @Test
    fun `a host this network cannot find is left at once while the others are found, and said so`() = runBlocking {
        val asked = ArrayList<PortalHost>()
        val said = ArrayList<String>()
        val r = send(onState = { said += it }, othersResolve = { it == PortalHost.LITTERBOX }) { host, _, _, body ->
            asked += host
            drain(body)
            if (host == PortalHost.LITTERBOX) throw java.net.UnknownHostException("litter.catbox.moe")
            "https://${host.name}/x"
        }.run()
        // No second try there: the name will not be found a few seconds later either.
        assertEquals(listOf(PortalHost.LITTERBOX, PortalHost.X0AT), asked)
        assertTrue(r.failed.isEmpty())
        assertEquals(setOf(PortalHost.X0AT), r.used[0])
        assertTrue(said.toString(), said.any { PortalUpload.unfoundLine("Litterbox") in it })
        // Handed back, so the next send tries it last and the Hosts card says why.
        assertEquals(mapOf(PortalHost.LITTERBOX to PortalUpload.UNFOUND), r.benched)
    }

    @Test
    fun `a name not found while no host is found is the phone's lost network, tried again as a drop`() = runBlocking {
        val asked = ArrayList<PortalHost>()
        val r = send { host, _, _, body ->
            asked += host
            drain(body)
            if (asked.size == 1) throw java.io.IOException("upload failed", java.net.UnknownHostException("litter.catbox.moe"))
            "https://${host.name}/x"
        }.run()
        assertEquals(listOf(PortalHost.LITTERBOX, PortalHost.LITTERBOX), asked)
        assertEquals(setOf(PortalHost.LITTERBOX), r.used[0])
        assertTrue(r.benched.isEmpty())
    }

    @Test
    fun `a name not found is seen under whatever wraps it`() {
        assertTrue(PortalUpload.notFound(java.net.UnknownHostException("temp.sh")))
        assertTrue(PortalUpload.notFound(java.io.IOException("a", java.io.IOException("b", java.net.UnknownHostException("temp.sh")))))
        assertEquals(false, PortalUpload.notFound(java.net.SocketException("Connection reset")))
        assertEquals(false, PortalUpload.notFound(java.net.ConnectException("refused")))
    }

    @Test
    fun `connections a host cuts together leave it, never a second try there`() = runBlocking {
        val items = many(12)
        val plan = items.indices.map { PlanPart(it, 0, 1_000, listOf(PortalHost.LITTERBOX, PortalHost.X0AT)) }
        val asked = java.util.Collections.synchronizedList(ArrayList<PortalHost>())
        val r = send(plan = plan, items = items) { host, _, _, body ->
            asked += host
            delay(20)
            drain(body)
            if (host == PortalHost.LITTERBOX) throw java.net.SocketException("Connection reset")
            "https://${host.name}/x"
        }.run()
        assertTrue(asked.toString(), asked.count { it == PortalHost.LITTERBOX } <= PortalUpload.PER_HOST)
        assertTrue(r.failed.isEmpty())
        assertTrue(r.used.values.all { it == setOf(PortalHost.X0AT) })
    }

    @Test
    fun `a cut on two hosts at once is the phone's connection and leaves neither`() = runTest {
        val items = many(8)
        val plan = items.indices.map { PlanPart(it, 0, 1_000, listOf(PortalHost.LITTERBOX, PortalHost.X0AT)) }
        val calls = HashMap<PortalHost, Int>()
        val r = send(plan = plan, items = items, clock = { testScheduler.currentTime }) { host, _, _, body ->
            val n = (calls[host] ?: 0) + 1
            calls[host] = n
            drain(body)
            // Litterbox loses two pieces at 20 and 30 ms, x0.at one between them.
            when {
                host == PortalHost.LITTERBOX && n == 1 -> { delay(20); throw java.net.SocketException("Connection reset") }
                host == PortalHost.LITTERBOX && n == 2 -> { delay(30); throw java.net.SocketException("Connection reset") }
                host == PortalHost.X0AT && n == 1 -> { delay(25); throw java.net.SocketException("Connection reset") }
            }
            "https://${host.name}/x"
        }.run()
        assertTrue(r.failed.isEmpty())
        // Each lost piece went up on its own host again.
        assertEquals(PortalUpload.PER_HOST, r.used.values.count { PortalHost.LITTERBOX in it })
    }

    @Test
    fun `a send stops trying again once its failed tries have thrown away its budget`() = runBlocking {
        val items = many(12, size = 20_000)
        val plan = items.indices.map { PlanPart(it, 0, 20_000, listOf(PortalHost.X0AT, PortalHost.ZERO_X0)) }
        val tries = java.util.concurrent.atomic.AtomicInteger()
        val r = send(plan = plan, items = items, budget = 50_000) { _, _, _, body ->
            tries.incrementAndGet()
            delay(20)
            drain(body)
            throw java.net.SocketException("Connection reset")
        }.run()
        // Without it, three tries on each of two hosts: 72.
        assertTrue("${tries.get()} tries", tries.get() <= 2 * PortalUpload.PER_HOST + 2)
        assertEquals(items.indices.toSet(), r.failed)
    }

    @Test
    fun `a file's pieces join in their own order whichever finishes first`() = runBlocking {
        val whole = PortalItem("big.bin", VPath.of("local", "/big.bin"), 3_000, "/big.bin")
        val plan = listOf(0L, 1_000L, 2_000L).map { PlanPart(0, it, 1_000, listOf(PortalHost.X0AT)) }
        var n = 0
        val r = send(plan = plan, items = listOf(whole)) { host, _, _, body ->
            val k = n++
            // The first piece is the slowest, the last the quickest.
            delay(300L - k * 100)
            drain(body)
            "https://${host.name}/$k"
        }.run()
        assertEquals(listOf("https://X0AT/0", "https://X0AT/1", "https://X0AT/2"), r.parts[0]!!.map { it.url })
    }

    @Test
    fun `the last host left is never cut for being slow`() = runTest {
        val asked = ArrayList<PortalHost>()
        val only = PlanPart(0, 0, bytes.size.toLong(), listOf(PortalHost.LITTERBOX))
        val r = send(plan = listOf(only), clock = { testScheduler.currentTime }) { host, _, _, body ->
            asked += host
            delay(10 * 60_000L)
            drain(body)
            "https://${host.name}/x"
        }.run()
        assertEquals(listOf(PortalHost.LITTERBOX), asked)
        assertEquals(setOf(PortalHost.LITTERBOX), r.used[0])
        assertTrue(r.refused.isEmpty())
    }
}
