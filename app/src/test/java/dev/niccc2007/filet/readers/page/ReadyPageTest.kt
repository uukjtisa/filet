package dev.niccc2007.filet.readers.page

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadyPageTest {
    @Test fun `none is made where memory is short`() {
        assertEquals(true, ReadyPage.room(small = false, low = false, freeMb = 2_400))
        assertEquals(false, ReadyPage.room(small = false, low = false, freeMb = ReadyPage.LEAST_FREE_MB - 1))
        assertEquals(false, ReadyPage.room(small = false, low = true, freeMb = 2_400))
        assertEquals(false, ReadyPage.room(small = true, low = false, freeMb = 2_400))
    }

    @Test fun `a service in the foreground is not something on the screen`() {
        assertEquals(true, ReadyPage.seen(100))
        assertEquals("behind another app's dialogue", true, ReadyPage.seen(200))
        assertEquals("a service", false, ReadyPage.seen(125))
        assertEquals("in the background", false, ReadyPage.seen(400))
    }
}
