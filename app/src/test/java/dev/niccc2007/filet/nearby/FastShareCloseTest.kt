package dev.niccc2007.filet.nearby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sending phone's side of a closed fast share: when it may end, what holds sharing on, and
 * how each phone's row ends.
 */
class FastShareCloseTest {

    private val now = 1_000_000_000L

    private fun r(
        said: String? = "asked",
        told: FastAnswer? = null,
        seen: FastSeen? = null,
        active: Int = 0,
        ago: Long = 0,
    ) = FastEnd.Receiver(said, told, seen, active, now - ago)

    @Test fun `a phone downloading now always holds a closed share`() {
        assertTrue(FastEnd.waitsOn(r(active = 1, ago = FastEnd.WAIT_MS * 3), now))
        assertTrue(FastEnd.waitsOn(r(told = FastAnswer(true, 0, 3), active = 1), now))
    }

    @Test fun `a decline or the done-taking word lets it go`() {
        assertFalse(FastEnd.waitsOn(r(told = FastAnswer(true, 0, 3)), now))
        assertFalse(FastEnd.waitsOn(r(told = FastAnswer(false, 3, 3, got = 3)), now))
        assertFalse(FastEnd.waitsOn(r(told = FastAnswer(false, 3, 3, got = 1, stopped = true)), now))
    }

    @Test fun `an accepted phone that has not said it is done is waited for, up to ten minutes`() {
        val accepted = FastAnswer(false, 3, 3)
        assertTrue(FastEnd.waitsOn(r(told = accepted, ago = FastEnd.WAIT_MS - 1), now))
        assertFalse(FastEnd.waitsOn(r(told = accepted, ago = FastEnd.WAIT_MS), now))
    }

    @Test fun `a phone that took files and never says done is let go a minute after its last download`() {
        assertTrue(FastEnd.waitsOn(r(said = null, seen = FastSeen.FETCHING, ago = FastEnd.QUIET_MS - 1), now))
        assertFalse(FastEnd.waitsOn(r(said = null, seen = FastSeen.FETCHING, ago = FastEnd.QUIET_MS), now))
    }

    @Test fun `a push that never reached the phone holds nothing`() {
        assertFalse(FastEnd.waitsOn(r(said = PushReply.UNREACHED), now))
        assertFalse(FastEnd.waitsOn(r(said = "blocked"), now))
        assertFalse(FastEnd.waitsOn(r(said = PushReply.NONE), now))
    }

    @Test fun `an unanswered ask holds the share for ten minutes`() {
        assertTrue(FastEnd.waitsOn(r(ago = FastEnd.WAIT_MS - 1), now))
        assertFalse(FastEnd.waitsOn(r(ago = FastEnd.WAIT_MS), now))
    }

    @Test fun `a closed share ends once no phone holds it, at once with none`() {
        assertTrue(FastEnd.drained(emptyList(), now))
        assertTrue(FastEnd.drained(listOf(r(told = FastAnswer(true, 0, 1)), r(said = PushReply.UNREACHED)), now))
        assertFalse(FastEnd.drained(listOf(r(told = FastAnswer(true, 0, 1)), r(active = 1)), now))
    }

    @Test fun `sharing is not idle while a download streams, however long`() {
        val long = now - 90 * 60_000L
        assertFalse(ServerIdle.expired(30, long, now, streaming = 1))
        assertTrue(ServerIdle.expired(30, long, now, streaming = 0))
        assertFalse(ServerIdle.expired(30, now - 29 * 60_000L, now, streaming = 0))
        assertFalse(ServerIdle.expired(0, long, now, streaming = 0))
    }

    @Test fun `running downloads are counted per share and phone`() {
        val run = Running<Pair<String, String>>()
        run.begin("k" to "a")
        run.begin("k" to "a")
        run.begin("k" to "b")
        assertEquals(2, run.count("k" to "a"))
        assertEquals(3, run.total())
        run.end("k" to "a")
        run.end("k" to "a")
        run.end("k" to "a")
        assertEquals(0, run.count("k" to "a"))
        assertEquals(mapOf(("k" to "b") to 1), run.snapshot())
    }

    @Test fun `a last word is never taken back by an earlier telling arriving late`() {
        val received = FastAnswer(false, 3, 3, got = 3)
        val accepted = FastAnswer(false, 3, 3)
        assertEquals(received, PushRow.merge(received, accepted))
        assertEquals(received, PushRow.merge(accepted, received))
        assertEquals(accepted, PushRow.merge(null, accepted))
        val declined = FastAnswer(true, 0, 3)
        assertEquals(declined, PushRow.merge(declined, accepted))
    }

    @Test fun `every ending has its own words on the sender's row`() {
        fun row(why: String?) = PushRow.detail("asked", null, false, PushRow.answerOf("declined", 0, 3, why = why))
        assertEquals("Declined", row(null))
        assertEquals("Declined", row(OfferEnd.DISMISSED.word))
        assertEquals("No answer in 10 minutes", row(OfferEnd.EXPIRED.word))
        assertEquals("They lost touch with this phone", row(OfferEnd.GONE.word))
        assertEquals("Replaced by a newer send", row(OfferEnd.REPLACED.word))
        assertEquals("Their Filet closed before answering", row(OfferEnd.RESTARTED.word))
        assertEquals("They are not taking pushes from this phone", row(OfferEnd.BLOCKED.word))
    }

    @Test fun `a row nobody answered stops waiting after ten minutes`() {
        assertEquals("Sent: waiting for them to accept", PushRow.detail("asked", null, false))
        assertEquals("No answer in 10 minutes", PushRow.detail("asked", null, false, quiet = true))
        assertFalse(PushRow.answered("asked", null, quiet = true))
        // Taking the files is never "no answer", however long it has been.
        assertEquals("Answered: taking the files", PushRow.detail("asked", FastSeen.FETCHING, false, quiet = true))
    }

    @Test fun `an older sender's answer with no word reads as a decline`() {
        val a = PushRow.answerOf("declined", 0, 2)
        assertTrue(a!!.declined)
        assertNull(a.why)
    }
}
