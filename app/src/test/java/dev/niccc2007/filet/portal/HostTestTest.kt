package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.transfer.HttpStatusException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class HostTestTest {

    @Test
    fun `test file is named test dot txt, says what it is, and is its stated size`() {
        assertEquals("test.txt", HostTest.NAME)
        assertEquals(HostTest.SIZE, HostTest.TEXT.size)
        assertTrue(String(HostTest.TEXT).startsWith("Filet host test\n"))
    }

    @Test
    fun `a quick answer with a link passes`() {
        val t = HostTest.of(at = 5, ms = 420, error = null)
        assertTrue(t.ok)
        assertEquals("Took test.txt in 0.4 s", t.said)
    }

    @Test
    fun `an answer slower than the limit for a small file fails, saying how long`() {
        val t = HostTest.of(at = 5, ms = HostTest.SLOW_MS + 14_000, error = null)
        assertFalse(t.ok)
        assertEquals("Took test.txt, but only after 34 s", t.said)
    }

    @Test
    fun `each failure is said in its own words`() {
        fun said(e: Throwable) = HostTest.of(0, 100, e).also { assertFalse(it.ok) }.said
        assertEquals("No answer in 60 s", said(HostTest.TimedOut()))
        assertEquals("Answered 500", said(HttpStatusException(500, "server error")))
        assertEquals("Can't be found from this network", said(java.net.UnknownHostException("x0.at")))
        assertEquals("Took it, but gave no link back", said(IOException("x0.at ${HostTest.GAVE_NO_LINK}")))
        assertTrue(said(IllegalStateException("odd")).startsWith("Failed: odd"))
    }

    @Test
    fun `a failed test makes its host tired only while it is fresh`() {
        val failed = HostTest(at = 1_000, ok = false, ms = 60_000, said = "No answer in 60 s")
        val passed = HostTest(at = 1_000, ok = true, ms = 300, said = "Took test.txt in 0.3 s")
        val tests = mapOf(PortalHost.ZERO_X0 to failed, PortalHost.X0AT to passed)
        assertEquals(setOf(PortalHost.ZERO_X0), HostTest.tiredNow(tests, now = 1_000 + 60_000))
        assertEquals(emptySet<PortalHost>(), HostTest.tiredNow(tests, now = 1_000 + HostTest.FRESH_MS))
        // A clock set back before the test never makes a host tired for good.
        assertEquals(emptySet<PortalHost>(), HostTest.tiredNow(tests, now = 0))
    }

    @Test
    fun `a tired host is tried last from the first piece, and keeps its place among the rest`() {
        val hosts = listOf(PortalHost.ZERO_X0, PortalHost.UGUU, PortalHost.X0AT)
        assertEquals(
            listOf(PortalHost.UGUU, PortalHost.X0AT, PortalHost.ZERO_X0),
            PortalPlan.tryOrder(hosts, emptyMap(), tired = setOf(PortalHost.ZERO_X0)),
        )
        // Every host tired: the order is the plan's own.
        assertEquals(hosts, PortalPlan.tryOrder(hosts, emptyMap(), tired = hosts.toSet()))
    }

    @Test
    fun `a readable host that failed its test is not offered the list first`() {
        val hosts = listOf(PortalHost.X0AT, PortalHost.LITTERBOX, PortalHost.UGUU)
        assertEquals(
            listOf(PortalHost.X0AT, PortalHost.UGUU, PortalHost.LITTERBOX),
            PortalPlan.listOrder(hosts, emptyMap(), tired = setOf(PortalHost.LITTERBOX)),
        )
        assertEquals(PortalHost.LITTERBOX, PortalPlan.listOrder(hosts, emptyMap()).first())
    }
}
