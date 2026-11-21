package dev.niccc2007.filet.nearby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A push row tells the truth when the push's own reply goes missing. See [PushRow], [NetHost]. */
class PushRowTest {

    private fun offer(from: String, key: String) = PushOffer(from, from, "http://x", key, listOf(PushFile("a.jpg", 1, false)), 0, false)

    @Test fun `the other phone's ask reads as sent and waiting, never as no answer`() {
        assertEquals("Sent: waiting for them to accept", PushRow.detail("ask", null, paired = false))
        assertEquals("Sent: waiting for them to accept", PushRow.detail("asked", null, paired = false))
        assertTrue(PushRow.answered("ask", null))
    }

    @Test fun `a new send from a phone replaces what it had waiting`() {
        val old1 = offer("A", "k1")
        val other = offer("B", "k2")
        val new = offer("A", "k3")
        assertEquals(listOf(other, new), PushRules.arrive(listOf(old1, other), new))
    }

    @Test fun `answering one never brings back a send that was put off`() {
        val a = offer("A", "k1")
        val b = offer("B", "k2")
        assertEquals(b, PushRules.next(listOf(a, b), putOff = setOf(a.id)))
        assertEquals(null, PushRules.next(listOf(a), putOff = setOf(a.id)))
    }


    @Test
    fun `a lost reply no longer reads as no answer when the other phone took the files`() {
        // The negative control: with nothing seen, a reply that never came still says so.
        assertEquals("Sent, no reply yet", PushRow.detail(PushReply.UNANSWERED, null, paired = false))
        assertEquals("Answered: taking the files", PushRow.detail(PushReply.UNANSWERED, FastSeen.FETCHING, paired = false))
        assertEquals("Answered: taking the files", PushRow.detail("none", FastSeen.FETCHING, paired = false))
        assertTrue(PushRow.answered(PushReply.UNANSWERED, FastSeen.FETCHING))
    }

    @Test
    fun `the other phone asking about the share means it holds the offer`() {
        assertEquals("Sent: waiting for them to accept", PushRow.detail(PushReply.UNANSWERED, FastSeen.ASKED, paired = true))
        assertEquals("Sent: waiting for them to accept", PushRow.detail(PushReply.SENDING, FastSeen.ASKED, paired = true))
        // A specific answer it gave is kept over the general one.
        assertEquals("Waiting: their pop-ups are off", PushRow.detail("held", FastSeen.ASKED, paired = true))
    }

    @Test
    fun `fetching is never undone by a later question`() {
        var s: FastSeen? = null
        s = PushRow.seen(s, fetching = false)
        assertEquals(FastSeen.ASKED, s)
        s = PushRow.seen(s, fetching = true)
        s = PushRow.seen(s, fetching = false)
        assertEquals(FastSeen.FETCHING, s)
    }

    @Test
    fun `untouched rows read as before`() {
        assertEquals("Tap to send", PushRow.detail(null, null, paired = false))
        assertEquals("Paired", PushRow.detail(null, null, paired = true))
        assertEquals("They are not taking pushes from this phone", PushRow.detail("blocked", null, paired = false))
        assertFalse(PushRow.answered(PushReply.UNREACHED, null))
        assertFalse(PushRow.answered(null, null))
    }

    @Test
    fun `an IPv6 address makes a working link`() {
        assertEquals("192.168.1.4:8790", NetHost.authority("192.168.1.4", 8790))
        assertEquals("[2001:db8::7]:8790", NetHost.authority("2001:db8::7", 8790))
        assertEquals("[fe80::1c2]:8790", NetHost.authority("fe80::1c2%wlan0", 8790))
        // Parsed back, the host is what went in - the unbracketed form is not even a URL host.
        assertEquals("[2001:db8::7]", java.net.URI("http://" + NetHost.authority("2001:db8::7", 8790) + "/api").host)
        assertEquals(8790, java.net.URI("http://" + NetHost.authority("2001:db8::7", 8790) + "/api").port)
    }

    @Test
    fun `an address as a dual-stack server sees it is matched to the phone`() {
        assertEquals("192.168.1.4", NetHost.plain("::ffff:192.168.1.4"))
        assertEquals("192.168.1.4", NetHost.plain("/192.168.1.4"))
        assertEquals("2001:db8::7", NetHost.plain("2001:db8::7"))
        assertEquals("fe80::1c2", NetHost.plain("fe80::1c2%wlan0"))
    }

    @Test
    fun `the answer told back outranks what was guessed`() {
        val declined = PushRow.answerOf("declined", 0, 9)
        assertEquals("Declined", PushRow.detail("ask", FastSeen.ASKED, paired = false, told = declined))
        assertFalse(PushRow.answered("ask", FastSeen.ASKED, declined))
        val some = PushRow.answerOf("accepted", 4, 9)
        assertEquals("Accepted 4 of 9", PushRow.detail("ask", FastSeen.FETCHING, paired = false, told = some))
        assertTrue(PushRow.answered("ask", null, some))
        val all = PushRow.answerOf("accepted", 9, 9)
        assertEquals("Accepted", PushRow.detail("ask", FastSeen.ASKED, paired = false, told = all))
        assertEquals("Answered: taking the files", PushRow.detail("ask", FastSeen.FETCHING, paired = false, told = all))
    }

    @Test
    fun `once the files are in, the row says how it ended`() {
        val whole = PushRow.answerOf("received", 5, 5, got = 5)
        assertEquals("Received all 5", PushRow.detail("ask", FastSeen.FETCHING, paired = false, told = whole))
        assertTrue(PushRow.answered("ask", FastSeen.FETCHING, whole))
        val one = PushRow.answerOf("received", 1, 1, got = 1)
        assertEquals("Received", PushRow.detail("ask", FastSeen.FETCHING, paired = false, told = one))
        val part = PushRow.answerOf("received", 4, 5, got = 4)
        assertEquals("Received 4 of 5", PushRow.detail("ask", FastSeen.FETCHING, paired = false, told = part))
        val cut = PushRow.answerOf("received", 4, 5, got = 2, stopped = true)
        assertEquals("Stopped after 2 of 4", PushRow.detail("ask", FastSeen.FETCHING, paired = false, told = cut))
        val none = PushRow.answerOf("received", 4, 5, got = 0, stopped = true)
        assertEquals("Stopped: nothing arrived", PushRow.detail("ask", FastSeen.FETCHING, paired = false, told = none))
        // More arrived than were taken is held to what was taken.
        assertEquals(3, PushRow.answerOf("received", 3, 5, got = 9)!!.got)
    }

    @Test
    fun `anything that is not an answer is ignored`() {
        assertEquals(null, PushRow.answerOf("maybe", 1, 3))
        assertEquals(null, PushRow.answerOf("accepted", 1, 0))
        // A count past what was sent is held to it.
        assertEquals(FastAnswer(false, 3, 3), PushRow.answerOf("accepted", 7, 3))
    }

    @Test
    fun `the ticked files are taken, and names match once each`() {
        assertEquals(listOf(0, 2), PushRules.taken(3, setOf(1)))
        assertEquals(listOf(0, 1, 2), PushRules.taken(3, emptySet()))
        // Two files named alike: asking for one takes the first only.
        assertEquals(listOf(0, 2), PushRules.pick(listOf("a.jpg", "a.jpg", "b.mp4"), listOf("a.jpg", "b.mp4")))
        assertEquals(listOf(0, 1), PushRules.pick(listOf("a.jpg", "a.jpg"), listOf("a.jpg", "a.jpg")))
        assertEquals(emptyList<Int>(), PushRules.pick(listOf("a.jpg"), listOf("gone.png")))
    }
}
