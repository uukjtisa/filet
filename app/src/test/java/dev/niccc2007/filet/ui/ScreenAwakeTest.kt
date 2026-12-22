package dev.niccc2007.filet.ui

import dev.niccc2007.filet.handlers.HandlerId
import dev.niccc2007.filet.readers.DocEngines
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

    @Test fun `a book keeps it on, always, with nothing to switch`() {
        assertTrue(ScreenAwake.wanted(ScreenAwake.whereFor(HandlerId.BOOK), playing = false))
        for (name in listOf("a.epub", "a.mobi", "a.azw3", "a.fb2", "a.cbz", "a.cbr")) assertTrue(name, DocEngines.isBook(name))
    }
}
