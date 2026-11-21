package dev.niccc2007.filet.nearby

import dev.niccc2007.filet.nearby.BootMark.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether the start after a restart ran. See [BootMark]. */
class BootMarkTest {

    private val late = BootMark.GRACE_MS + 1

    private fun state(seen: Int?, current: Int?, first: Int? = 1, asked: Int? = null, up: Long = late) =
        BootMark.state(seen = seen, first = first, asked = asked, current = current, uptimeMs = up)

    @Test fun `it ran when the boot it saw is this one`() {
        assertEquals(State.STARTED, state(seen = 41, current = 41))
        assertEquals(State.STARTED, state(seen = 41, current = 41, up = 5_000))
    }

    @Test fun `a boot that came and went without it is a block`() {
        assertEquals(State.BLOCKED, state(seen = 40, current = 41))
    }

    @Test fun `blocked from the very first restart still reads as blocked`() {
        // Nothing was ever seen, but Filet first ran in boot 40 and this is boot 41.
        assertEquals(State.BLOCKED, state(seen = null, current = 41, first = 40))
    }

    @Test fun `no restart since Filet first ran says nothing`() {
        assertEquals(State.UNKNOWN, state(seen = null, current = 41, first = 41))
        assertEquals(State.UNKNOWN, state(seen = null, current = 41, first = null))
    }

    @Test fun `too soon after a restart nothing is claimed`() {
        assertEquals(State.UNKNOWN, state(seen = 40, current = 41, up = BootMark.GRACE_MS - 1))
    }

    @Test fun `a phone that doesn't count its boots says nothing`() {
        assertEquals(State.UNKNOWN, state(seen = 40, current = null))
    }

    @Test fun `allowed in this boot waits for the next restart instead of asking again`() {
        assertEquals(State.ASKED, state(seen = 40, current = 41, asked = 41))
        // Asked in an earlier boot proves nothing about this one.
        assertEquals(State.BLOCKED, state(seen = 40, current = 42, asked = 41))
        // Seen working beats asked.
        assertEquals(State.STARTED, state(seen = 41, current = 41, asked = 41))
    }

    @Test fun `what each state means to Network check and to the permissions list`() {
        assertEquals(true, BootMark.startedThisBoot(State.STARTED))
        assertEquals(false, BootMark.startedThisBoot(State.BLOCKED))
        assertNull(BootMark.startedThisBoot(State.ASKED))
        assertNull(BootMark.startedThisBoot(State.UNKNOWN))
        assertTrue(BootMark.counted(State.STARTED))
        assertTrue(BootMark.counted(State.ASKED))
        assertFalse(BootMark.counted(State.BLOCKED))
        assertFalse(BootMark.counted(State.UNKNOWN))
    }
}
