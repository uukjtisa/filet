package dev.niccc2007.filet.nearby

import dev.niccc2007.filet.nearby.InboxMark.Found
import dev.niccc2007.filet.nearby.InboxMark.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxMarkTest {
    private val heldAt = 1_000_000L

    @Test
    fun `a fresh process with this boot's note still there means something stopped the listening`() {
        assertEquals(Found.STOPPED, InboxMark.found("7:$heldAt", current = 7, heldNow = false, updatedAt = 500L, awayMs = 60_000))
    }

    @Test
    fun `a restart, an update after the note, a clean stop or no boot count are not a stop`() {
        // The phone restarted: the note is from the boot before.
        assertEquals(Found.NOTHING, InboxMark.found("6:$heldAt", current = 7, heldNow = false, updatedAt = null, awayMs = null))
        // The app was installed over it, which ends the process too.
        assertEquals(Found.NOTHING, InboxMark.found("7:$heldAt", current = 7, heldNow = false, updatedAt = heldAt + 1, awayMs = null))
        // Stopped cleanly: no note.
        assertEquals(Found.NOTHING, InboxMark.found(null, current = 7, heldNow = false, updatedAt = null, awayMs = null))
        // A phone that does not count its boots can't tell.
        assertEquals(Found.NOTHING, InboxMark.found("7:$heldAt", current = null, heldNow = false, updatedAt = null, awayMs = null))
        assertEquals(Found.NOTHING, InboxMark.found("garbage", current = 7, heldNow = false, updatedAt = null, awayMs = null))
    }

    @Test
    fun `still holding after a while away is proof it survives, a short trip is not`() {
        assertEquals(Found.LIVED, InboxMark.found("7:$heldAt", current = 7, heldNow = true, updatedAt = null, awayMs = InboxMark.AWAY_MS))
        assertEquals(Found.NOTHING, InboxMark.found("7:$heldAt", current = 7, heldNow = true, updatedAt = null, awayMs = 30_000))
        assertEquals(Found.NOTHING, InboxMark.found("7:$heldAt", current = 7, heldNow = true, updatedAt = null, awayMs = null))
    }

    @Test
    fun `the latest thing seen decides`() {
        assertEquals(State.UNKNOWN, InboxMark.state(null, null, null))
        assertEquals(State.STOPPED, InboxMark.state(stoppedAt = 30, livedAt = 10, askedAt = 20))
        assertEquals(State.ASKED, InboxMark.state(stoppedAt = 10, livedAt = null, askedAt = 20))
        // Asked, and then it was seen to work.
        assertEquals(State.LIVES, InboxMark.state(stoppedAt = 10, livedAt = 30, askedAt = 20))
        // Asked, and then it was stopped again: the line comes back.
        assertEquals(State.STOPPED, InboxMark.state(stoppedAt = 40, livedAt = 30, askedAt = 20))
        assertTrue(InboxMark.shows(State.STOPPED))
        assertTrue(InboxMark.shows(State.UNKNOWN))
        assertFalse(InboxMark.shows(State.ASKED))
        assertFalse(InboxMark.shows(State.LIVES))
    }

    @Test
    fun `the maker's line says a stop it saw, else what can happen, and goes once both are proven`() {
        val w = IncomingWords
        assertEquals("Honor stopped Filet listening after it left the screen.", w.launchLine("Honor", State.STOPPED, null))
        assertEquals("Honor stopped Filet starting after the last restart.", w.launchLine("Honor", State.LIVES, BootMark.State.BLOCKED))
        assertEquals(
            "Honor can stop Filet listening in the background and after a restart, until it is allowed.",
            w.launchLine("Honor", State.UNKNOWN, BootMark.State.UNKNOWN),
        )
        assertEquals("Honor can stop Filet listening once it leaves the screen, until it is allowed.", w.launchLine("Honor", State.UNKNOWN, null))
        assertEquals("Honor can stop Filet starting after a restart until it is allowed.", w.launchLine("Honor", State.LIVES, BootMark.State.UNKNOWN))
        assertNull(w.launchLine("Honor", State.LIVES, null))
        assertNull(w.launchLine("Honor", State.ASKED, BootMark.State.STARTED))
    }
}
