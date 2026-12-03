package dev.niccc2007.filet.ui

import dev.niccc2007.filet.ui.ScreenAwake.Where
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a viewer keeps the screen from timing out. */
class ScreenAwakeTest {

    @Test fun `a full-screen player keeps it on only while playing`() {
        assertTrue(ScreenAwake.wanted(Where.MEDIA_PLAYER, playing = true))
        assertFalse("paused lets the phone's timeout run", ScreenAwake.wanted(Where.MEDIA_PLAYER, playing = false))
    }

    @Test fun `every other viewer keeps it on while it is open`() {
        assertTrue(ScreenAwake.wanted(Where.OTHER_VIEWER, playing = false))
    }
}
