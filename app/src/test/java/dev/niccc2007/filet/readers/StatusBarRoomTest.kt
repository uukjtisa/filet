package dev.niccc2007.filet.readers

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusBarRoomTest {
    @Test fun `a page is as high as the screen at every moment of the bar's way`() {
        for (bar in 0..96) {
            val given = 2400 - bar
            // Where it was put is seen a frame late, on the way in and on the way out.
            for (top in listOf(bar, (bar - 20).coerceAtLeast(0), (bar + 20).coerceAtMost(96))) assertEquals(2400, given + roomAbove(bar, 96, top))
        }
    }

    @Test fun `under a notice it doesn't reach up over it`() = assertEquals(0, roomAbove(bar = 96, whole = 96, top = 300))
}
