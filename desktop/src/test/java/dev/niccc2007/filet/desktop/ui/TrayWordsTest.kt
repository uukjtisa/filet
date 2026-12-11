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
    fun `the count holds only while the pointer is really on the card`() {
        val card = java.awt.Rectangle(1500, 820, 380, 196)
        assertTrue(TrayWords.held(java.awt.Point(1600, 900), card))
        assertFalse(TrayWords.held(java.awt.Point(100, 100), card))
        // A card not shown yet, or no pointer at all, never holds: the count runs.
        assertFalse(TrayWords.held(java.awt.Point(1600, 900), null))
        assertFalse(TrayWords.held(null, card))
    }

    @Test
    fun `the count runs on real time, holds under the pointer, and never goes below nothing`() {
        val five = TrayWords.CARD_MS * 1_000_000L
        // A late frame counts the whole time that passed, not one fixed step.
        assertEquals(five - 250_000_000L, TrayWords.after(five, 250_000_000L, held = false))
        assertEquals(five, TrayWords.after(five, 250_000_000L, held = true))
        assertEquals(0L, TrayWords.after(100L, 1_000_000_000L, held = false))
        assertEquals(five, TrayWords.after(five, -5L, held = false))
        assertEquals(1f, TrayWords.bar(TrayWords.CARD_MS.toLong()))
        assertEquals(0.5f, TrayWords.bar(TrayWords.CARD_MS / 2L))
        assertEquals(0f, TrayWords.bar(-3L))
    }
}
