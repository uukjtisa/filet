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
        // A name not found under another failure is still said as one.
        assertEquals("Can't be found from this network", said(IOException("upload failed", java.net.UnknownHostException("temp.sh"))))
        // The read back after the upload: a host that took the file must give it back, the same.
        assertEquals("Took it, but had lost it a moment later", said(HostTest.GaveBack(HostTest.GONE_AT_ONCE)))
        assertEquals("Took it, but gave back something else", said(HostTest.GaveBack(HostTest.OTHER_BACK)))
        assertTrue(said(IllegalStateException("odd")).startsWith("Failed: odd"))
    }

    @Test
    fun `a host a send left is tried last by the next sends, until a test passes`() {
        val passed = HostTest(at = 1_000, ok = true, ms = 300, said = "Took test.txt in 0.3 s")
        val tests = mapOf(PortalHost.LITTERBOX to passed, PortalHost.X0AT to passed)
        val after = HostTest.afterSend(tests, mapOf(PortalHost.LITTERBOX to "Refused a send (403)"), now = 5_000)
        assertEquals(setOf(PortalHost.LITTERBOX), HostTest.tiredNow(after, now = 6_000))
        assertEquals("Refused a send (403) · tried last until T", HostTest.line(after[PortalHost.LITTERBOX], null, on = true, now = 6_000) { "T" })
        // Over once it is no longer fresh, or a test of the host passes again.
        assertEquals(emptySet<PortalHost>(), HostTest.tiredNow(after, now = 5_000 + HostTest.FRESH_MS))
        assertEquals(emptySet<PortalHost>(), HostTest.tiredNow(after + (PortalHost.LITTERBOX to passed.copy(at = 7_000)), now = 8_000))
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

    private val timeOf: (Long) -> String = { "t$it" }

    @Test
    fun `the line under a host counts while it tests, then says how it went and when`() {
        val at = 1_000_000L
        assertEquals("Uploading test.txt… 14 s", HostTest.line(null, testingSince = at, on = true, now = at + 14_500, timeOf = timeOf))
        assertEquals(null, HostTest.line(null, null, on = true, now = at, timeOf = timeOf))
        val passed = HostTest.of(at, 600, null)
        assertEquals("Took test.txt in 0.6 s · just now", HostTest.line(passed, null, on = true, now = at + 20_000, timeOf = timeOf))
        assertEquals("Took test.txt in 0.6 s · 3 min ago", HostTest.line(passed, null, on = true, now = at + 3 * 60_000, timeOf = timeOf))
        assertEquals("Took test.txt in 0.6 s · at t$at", HostTest.line(passed, null, on = true, now = at + 2 * 60 * 60_000, timeOf = timeOf))
    }

    @Test
    fun `a failed host that is on says until when sends try it last, one that is off only says when`() {
        val at = 1_000_000L
        val failed = HostTest.of(at, 60_000, HostTest.TimedOut())
        assertEquals(
            "No answer in 60 s · tried last until t${at + HostTest.FRESH_MS}",
            HostTest.line(failed, null, on = true, now = at + 60_000, timeOf = timeOf),
        )
        assertEquals("No answer in 60 s · 1 min ago", HostTest.line(failed, null, on = false, now = at + 60_000, timeOf = timeOf))
        // Once it no longer holds the host back, the line stops saying it does.
        assertEquals("No answer in 60 s · at t$at", HostTest.line(failed, null, on = true, now = at + HostTest.FRESH_MS + 60 * 60_000, timeOf = timeOf))
    }

    @Test
    fun `test all sums up, naming only the failed hosts that are on`() {
        val ok = HostTest(0, true, 500, "")
        val no = HostTest(0, false, 60_000, "")
        val all = mapOf(
            PortalHost.LITTERBOX to ok, PortalHost.ZERO_X0 to no, PortalHost.UGUU to ok,
            PortalHost.TMPFILES to no, PortalHost.X0AT to ok,
        )
        assertEquals(
            "3 of 5 hosts took test.txt. 0x0.st and tmpfiles are tried last for 30 minutes.",
            HostTest.summary(all, on = PortalHost.entries.toSet()),
        )
        assertEquals(
            "3 of 5 hosts took test.txt. 0x0.st is tried last for 30 minutes.",
            HostTest.summary(all, on = PortalHost.entries.toSet() - PortalHost.TMPFILES),
        )
        assertEquals("All 2 hosts took test.txt.", HostTest.summary(mapOf(PortalHost.LITTERBOX to ok, PortalHost.X0AT to ok), on = emptySet()))
    }

    @Test
    fun `a fresh test decides a host's dot, on or off and whatever it keeps`() {
        val passed = HostTest(at = 1_000, ok = true, ms = 400, said = "")
        val failed = HostTest(at = 1_000, ok = false, ms = 60_000, said = "")
        assertEquals(HostMark.ANSWERED, PortalRules.mark(PortalHost.TMPFILES, on = true, last = null, test = passed, now = 2_000))
        assertEquals(HostMark.REFUSED, PortalRules.mark(PortalHost.TMPFILES, on = false, last = true, test = failed, now = 2_000))
        // A test past its time leaves the dot to the last send again.
        assertEquals(HostMark.OFF, PortalRules.mark(PortalHost.TMPFILES, on = false, last = true, test = failed, now = 1_000 + HostTest.FRESH_MS))
    }

    @Test
    fun `an empty file back says so, other bytes say so, the same bytes pass`() {
        assertEquals(HostTest.EMPTY_BACK, HostTest.backWas(ByteArray(0))?.message)
        assertEquals(HostTest.OTHER_BACK, HostTest.backWas("<html>".toByteArray())?.message)
        assertEquals(HostTest.GONE_AT_ONCE, HostTest.backWas(null)?.message)
        assertEquals(null, HostTest.backWas(HostTest.TEXT.copyOf()))
    }

    @Test
    fun `a host whose test lost the file is not used by a send, a slow one is only tried last`() {
        val empty = HostTest(1_000, false, 300, HostTest.EMPTY_BACK)
        val slow = HostTest(1_000, false, 40_000, "Took test.txt, but only after 40 s")
        val tests = mapOf(PortalHost.CATBOX to empty, PortalHost.TEMPSH to slow)
        val on = listOf(PortalHost.CATBOX, PortalHost.TEMPSH, PortalHost.FILEBIN)
        assertEquals(setOf(PortalHost.CATBOX), HostTest.losingNow(tests, 2_000))
        assertEquals(listOf(PortalHost.TEMPSH, PortalHost.FILEBIN), HostTest.keepers(on, tests, 2_000))
        // Past its time the test no longer keeps the host out.
        assertEquals(on, HostTest.keepers(on, tests, 1_000 + HostTest.FRESH_MS))
        // Every host on lost its file: nothing is left to send to.
        assertEquals(emptyList<PortalHost>(), HostTest.keepers(listOf(PortalHost.CATBOX), tests, 2_000))
    }

    @Test
    fun `the Hosts card says a losing host is not used, not tried last`() {
        val empty = HostTest(0, false, 300, HostTest.EMPTY_BACK)
        val line = HostTest.line(empty, null, on = true, now = 60_000) { "15:04" }
        assertEquals("${HostTest.EMPTY_BACK} · not used until 15:04", line)
    }
}
