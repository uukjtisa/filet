package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which folder totals breathe. See [TotalLook]. */
class TotalLookTest {

    @Test fun `a missing figure breathes only while an answer may still arrive`() {
        assertEquals(TotalLook.BREATHING_DASH, TotalLook.of(FolderTotal.Unknown, waiting = true))
        assertEquals(TotalLook.DASH, TotalLook.of(FolderTotal.Unknown, waiting = false))
        assertTrue(TotalLook.BREATHING_DASH.breathes)
        assertFalse(TotalLook.DASH.breathes)
    }

    @Test fun `a running walk breathes whatever the row expects, and a figure with nothing running is still`() {
        for (waiting in listOf(true, false)) {
            assertEquals(TotalLook.CONFIRMING, TotalLook.of(FolderTotal.Confirming(10), waiting))
            assertEquals(TotalLook.FIGURE, TotalLook.of(FolderTotal.AtLeast(10), waiting))
            assertEquals(TotalLook.FIGURE, TotalLook.of(FolderTotal.Settled(10), waiting))
        }
        assertTrue(TotalLook.CONFIRMING.breathes)
        assertFalse(TotalLook.FIGURE.breathes)
    }
}
