package dev.niccc2007.filet.stream

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveBusyTest {
    /** A drive of each test's own, since what is open is kept for the whole app. */
    private fun on(drive: String, file: String = "a.mp4") = VPath.of("webdav", "/$drive/$file")

    @Test
    fun `a drive resting between two reads of a film is still busy`() {
        val s = DriveBusy.opened(on("film"), now = 1_000)
        s.moved(now = 2_000)
        assertTrue("the player lives off what was read ahead", DriveBusy.waitMs(on("film", "b.mp4"), now = 18_000) > 0)
        assertEquals("another drive is not", 0L, DriveBusy.waitMs(on("other"), now = 2_000))
        DriveBusy.ended(s)
        assertEquals(0L, DriveBusy.waitMs(on("film"), now = 2_001))
    }

    @Test
    fun `a paused video leaves the drive free, and so does one kept only for a seek`() {
        val s = DriveBusy.opened(on("paused"), now = 0)
        assertEquals(0L, DriveBusy.waitMs(on("paused"), now = DriveBusy.TAKING_MS))
        s.moved(now = 90_000)
        assertTrue(DriveBusy.waitMs(on("paused"), now = 90_001) > 0)
        s.held = true
        assertEquals(0L, DriveBusy.waitMs(on("paused"), now = 90_001))
        DriveBusy.ended(s)
    }

    @Test
    fun `a preview's clip counts for a moment`() {
        DriveBusy.note(on("clip"), now = 1_000)
        assertEquals(1_000L, DriveBusy.waitMs(on("clip"), now = 1_500))
        assertEquals(0L, DriveBusy.waitMs(on("clip"), now = 1_000 + DriveBusy.QUIET_MS))
    }
}
