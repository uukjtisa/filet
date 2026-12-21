package dev.niccc2007.filet.desktop.ui

import dev.niccc2007.filet.desktop.Autostart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrayWordsTest {
    @Test
    fun `only a start with this computer that asks for it opens in the tray`() {
        assertTrue(startsInTray(arrayOf(Autostart.FLAG), trayAtStart = true, traySupported = true))
        assertFalse("opened by hand", startsInTray(emptyArray(), trayAtStart = true, traySupported = true))
        assertFalse("not asked for", startsInTray(arrayOf(Autostart.FLAG), trayAtStart = false, traySupported = true))
        assertFalse("no tray to start in", startsInTray(arrayOf(Autostart.FLAG), trayAtStart = true, traySupported = false))
    }

    @Test
    fun `the card says what it is doing and where`() {
        assertEquals("Sharing from the tray" to "3 folders at 192.168.1.5:8322", TrayWords.card(true, 3, "192.168.1.5:8322"))
        assertEquals("Sharing from the tray" to "1 folder shared", TrayWords.card(true, 1, null))
        assertEquals("Running in the tray", TrayWords.card(false, 2, null).first)
        assertEquals("192.168.1.5:8322", TrayWords.hostPort("http://192.168.1.5:8322/"))
    }

    @Test
    fun `the menu's first line is status and the count rounds up`() {
        assertEquals("Sharing · 2 folders · 192.168.1.5:8322", TrayWords.status(true, 2, "192.168.1.5:8322"))
        assertEquals("Not sharing", TrayWords.status(false, 2, "x"))
        assertEquals("Closing in 5s", TrayWords.closingIn(TrayWords.CARD_MS))
        assertEquals("Closing in 1s", TrayWords.closingIn(100))
        assertEquals("Closing in 0s", TrayWords.closingIn(-50))
    }

    @Test
    fun `the count runs from a fixed end, whatever happens meanwhile, and never goes below nothing`() {
        val end = 10_000_000_000L
        val five = TrayWords.CARD_MS * 1_000_000L
        assertEquals(five, TrayWords.leftAt(end, end - five))
        // A tick that comes late still lands where the real time says.
        assertEquals(five - 1_250_000_000L, TrayWords.leftAt(end, end - five + 1_250_000_000L))
        assertEquals(0L, TrayWords.leftAt(end, end))
        assertEquals(0L, TrayWords.leftAt(end, end + 3_000_000_000L))
        assertEquals(1f, TrayWords.bar(TrayWords.CARD_MS.toLong()))
        assertEquals(0.5f, TrayWords.bar(TrayWords.CARD_MS / 2L))
        assertEquals(0f, TrayWords.bar(-3L))
    }

    @Test
    fun `a second start's card says the tool was already running and what it is doing`() {
        assertEquals("Already running" to "Sharing 3 folders at 192.168.5.10:8322", TrayWords.already(true, 3, "192.168.5.10:8322"))
        assertEquals("Already running" to "Sharing 1 folder", TrayWords.already(true, 1, null))
        assertEquals("Already running" to "Not sharing", TrayWords.already(false, 0, null))
        assertEquals("No second copy was started.", TrayWords.hint(already = true))
        assertEquals("Open it again from the Filet mark in the tray.", TrayWords.hint(already = false))
    }
}
