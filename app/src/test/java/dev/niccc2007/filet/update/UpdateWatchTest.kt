package dev.niccc2007.filet.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live watcher's schedule and its offer rule ([UpdateWatch]). */
class UpdateWatchTest {

    private val t0 = 1_700_000_000_000L
    private val minute = 60_000L

    @Test
    fun `a return to the front reads at most once a minute`() {
        assertTrue("never read", UpdateWatch.readAtResume(t0, 0L))
        assertFalse("read 30 s ago", UpdateWatch.readAtResume(t0, t0 - 30_000L))
        assertTrue("read a minute ago", UpdateWatch.readAtResume(t0, t0 - minute))
        assertTrue("a clock set back", UpdateWatch.readAtResume(t0, t0 + 10 * minute))
    }

    @Test
    fun `while in front the next read is five minutes after the last`() {
        assertEquals(5 * minute, UpdateWatch.waitFor(t0, t0))
        assertEquals(3 * minute, UpdateWatch.waitFor(t0 + 2 * minute, t0))
        assertEquals(0L, UpdateWatch.waitFor(t0 + 9 * minute, t0))
        assertEquals("a clock set back waits one interval", 5 * minute, UpdateWatch.waitFor(t0, t0 + minute))
    }

    @Test
    fun `a release is offered once per answer, and again when the answer changed`() {
        val none = ReminderState()
        assertTrue("never offered", UpdateWatch.offerAgain("v0.7.1", none, null, null))
        assertFalse("offered under the same answer", UpdateWatch.offerAgain("v0.7.1", none, "v0.7.1", none))
        assertFalse("only the last check time moved", UpdateWatch.offerAgain("v0.7.1", none.copy(lastCheckedAt = t0), "v0.7.1", none))
        val later = applyChoice(RemindChoice.LATER, "0.7.1", t0, none, 7L)
        assertTrue("Later was tapped since; its three hours ran out", UpdateWatch.offerAgain("v0.7.1", later, "v0.7.1", none))
        assertTrue("a newer release", UpdateWatch.offerAgain("v0.7.2", none, "v0.7.1", none))
    }

    @Test
    fun `a newer release than the one put off shows at once, the one put off waits`() {
        val later = applyChoice(RemindChoice.LATER, "0.7.1", t0, ReminderState(), 7L)
        val installed = Version.parse("0.7.0")
        assertEquals(Gate.LATER_THIS_RUN, promptGate(Version.parse("0.7.1"), installed, later, t0 + minute, 7L))
        assertEquals(null, promptGate(Version.parse("0.7.2"), installed, later, t0 + minute, 7L))
        assertEquals(null, promptGate(Version.parse("0.7.1"), installed, later, t0 + LATER_MS, 7L))
    }
}
