package dev.niccc2007.filet.qr

import org.junit.Assert.assertEquals
import org.junit.Test

class QrShownTest {
    @Test
    fun aPlainNameIsKept() {
        assertEquals("Portal - Holiday photos", QrShown.fileName("Portal - Holiday photos"))
    }

    @Test
    fun charactersNoFileSystemTakesBecomeSpaces() {
        assertEquals("Fast share - a b c d e", QrShown.fileName("Fast share - a/b\\c:d*e"))
        assertEquals("Remotes - x y", QrShown.fileName("Remotes - x?\"<>|y"))
    }

    @Test
    fun spaceClosesUpAndEndsAreTrimmed() {
        assertEquals("Nearby - Pixel", QrShown.fileName("  Nearby -   Pixel\n\t "))
    }

    @Test
    fun aTrailingDotGoes() {
        assertEquals("Portal - notes", QrShown.fileName("Portal - notes..."))
    }

    @Test
    fun longNamesAreHeldTo80Characters() {
        assertEquals(80, QrShown.fileName("x".repeat(200)).length)
    }

    @Test
    fun nothingLeftIsQrCode() {
        assertEquals("QR code", QrShown.fileName(" /// "))
        assertEquals("QR code", QrShown.fileName(""))
    }
}
