package dev.niccc2007.filet.locker

import dev.niccc2007.filet.locker.LockerLeave.Row
import dev.niccc2007.filet.locker.LockerLeave.Way
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ask before a Locker file leaves, and the hand-off dialogue before it, as the round 6 mock draws them. */
class LockerLeaveTest {

    @Test fun `what is leaving reads as one name or a count`() {
        assertEquals("passport.jpg", LockerLeave.what(listOf("passport.jpg")))
        assertEquals("3 files", LockerLeave.what(listOf("a", "b", "c")))
        assertEquals("2 folders", LockerLeave.what(listOf("a", "b"), folders = 2))
        assertEquals("4 items", LockerLeave.what(listOf("a", "b", "c", "d"), folders = 1))
    }

    @Test fun `each way asks in its own words`() {
        val send = LockerLeave.ask(Way.SEND, "3 files", 3)
        assertEquals("Send out of the Locker?", send.title)
        assertEquals("3 files, to another app", send.sub)
        assertEquals("Send", send.go)
        assertEquals("Send out of the Locker", send.sheetTitle)
        assertEquals("Add", LockerLeave.ask(Way.NEARBY, "3 files", 3).go)
        assertEquals("photos.zip, into Download", LockerLeave.ask(Way.EXTRACT, "photos.zip", 1, "Download").sub)
        assertEquals("3 files, back where they came from", LockerLeave.ask(Way.RELEASE, "3 files", 3).sub)
        assertEquals("a.jpg, back where it came from", LockerLeave.ask(Way.RELEASE, "a.jpg", 1).sub)
    }

    @Test fun `one file is it, several are them`() {
        assertEquals("It lands unsealed, and is no longer in the Locker.", LockerLeave.ask(Way.MOVE, "a.jpg", 1, "Download").body)
        assertEquals("They land unsealed, and are no longer in the Locker.", LockerLeave.ask(Way.MOVE, "3 files", 3, "Download").body)
        assertEquals("Put this on the internet?", LockerLeave.ask(Way.PORTAL, "a.jpg", 1).title)
        assertEquals("Put these on the internet?", LockerLeave.ask(Way.PORTAL, "3 files", 3).title)
    }

    @Test fun `only portal warns, and its warning is read before the fingerprint`() {
        for (way in Way.entries) {
            val a = LockerLeave.ask(way, "3 files", 3, "Download")
            if (way == Way.PORTAL) {
                assertNotNull(a.warning)
                assertFalse(a.fingerprintFirst)
            } else {
                assertNull(way.name, a.warning)
                assertTrue(way.name, a.fingerprintFirst)
            }
        }
    }

    @Test fun `with the ask off nothing asks, but portal still warns`() {
        for (way in Way.entries) {
            assertTrue(way.name, LockerLeave.asks(way, askOn = true))
            assertEquals(way.name, way == Way.PORTAL, LockerLeave.asks(way, askOn = false))
        }
    }

    @Test fun `send to and open with warn only when a put-away lock is coming`() {
        assertNull(LockerLeave.handOff(Way.SEND, "3 files", 3, leaveLocks = true, awayLocks = false))
        val send = LockerLeave.handOff(Way.SEND, "3 files", 3, leaveLocks = false, awayLocks = true)!!
        assertEquals(LockerLeave.AWAY, send.title)
        assertEquals(listOf(Row.COPY_OUT, Row.FAST_INSTEAD, Row.KEEP), send.rows)
        val open = LockerLeave.handOff(Way.OPEN, "a.pdf", 1, leaveLocks = false, awayLocks = true, filetOpens = true)!!
        assertEquals(listOf(Row.COPY_OUT, Row.FILET_VIEWER, Row.KEEP), open.rows)
        val noViewer = LockerLeave.handOff(Way.OPEN, "a.xyz", 1, leaveLocks = false, awayLocks = true, filetOpens = false)!!
        assertEquals(listOf(Row.COPY_OUT, Row.KEEP), noViewer.rows)
    }

    @Test fun `nearby and fast share warn at any automatic lock, naming the one that comes first`() {
        assertNull(LockerLeave.handOff(Way.NEARBY, "3 files", 3, leaveLocks = false, awayLocks = false))
        assertEquals(LockerLeave.LEAVE, LockerLeave.handOff(Way.NEARBY, "3 files", 3, leaveLocks = true, awayLocks = true)!!.title)
        assertEquals(LockerLeave.AWAY, LockerLeave.handOff(Way.FAST, "3 files", 3, leaveLocks = false, awayLocks = true)!!.title)
        val nearby = LockerLeave.handOff(Way.NEARBY, "3 files", 3, leaveLocks = true, awayLocks = false)!!
        assertEquals(listOf(Row.GO_ON, Row.KEEP, Row.COPY_OUT), nearby.rows)
        assertEquals("Add them, listed while it is open", nearby.line(Row.GO_ON, Way.NEARBY, 3).first)
        assertEquals("Share it, while it is open", nearby.line(Row.GO_ON, Way.FAST, 1).first)
    }

    @Test fun `ways that land a plain copy on purpose need no hand-off`() {
        for (way in listOf(Way.PORTAL, Way.INSTALL, Way.EXTRACT, Way.COPY, Way.MOVE, Way.RELEASE)) {
            assertNull(way.name, LockerLeave.handOff(way, "3 files", 3, leaveLocks = true, awayLocks = true))
        }
    }
}
