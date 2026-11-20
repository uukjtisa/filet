package dev.niccc2007.filet.ui

import dev.niccc2007.filet.ui.ScreenAwake.Where
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a viewer keeps the screen from timing out. */
class ScreenAwakeTest {

    @Test fun `a full-screen player keeps it on only while playing`() {
        assertTrue(ScreenAwake.wanted(Where.MEDIA_PLAYER, playing = true, mediaOn = true, othersOn = false))
        assertFalse("paused lets the phone's timeout run", ScreenAwake.wanted(Where.MEDIA_PLAYER, playing = false, mediaOn = true, othersOn = false))
    }

    @Test fun `its switch off leaves the timeout alone even while playing`() {
        assertFalse(ScreenAwake.wanted(Where.MEDIA_PLAYER, playing = true, mediaOn = false, othersOn = true))
    }

    @Test fun `other viewers follow their own switch, off unless asked`() {
        assertFalse(ScreenAwake.wanted(Where.OTHER_VIEWER, playing = false, mediaOn = true, othersOn = false))
        assertTrue(ScreenAwake.wanted(Where.OTHER_VIEWER, playing = false, mediaOn = false, othersOn = true))
    }
}
