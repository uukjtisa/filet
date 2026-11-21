package dev.niccc2007.filet.nearby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a send from another Filet asks, how it looks, and what its card says. */
class IncomingRulesTest {

    // Listening with Filet closed is on by default now; these cases start from it switched off.
    private val card = IncomingSettings(ready = false)
    private fun size(n: Long) = "$n B"
    private fun f(name: String, size: Long = 10, dir: Boolean = false) = PushFile(name, size, dir)

    @Test
    fun `on screen the card is drawn inside Filet whatever the setting or the permission`() {
        assertEquals(AskPlace.IN_FILET, IncomingRules.place(inFront = true, canOverlay = true, card))
        assertEquals(AskPlace.IN_FILET, IncomingRules.place(inFront = true, canOverlay = false, card.copy(overApps = false)))
    }

    @Test
    fun `away it is drawn over other apps, or a notification without leave to draw or with the switch off`() {
        assertEquals(AskPlace.OVER_APPS, IncomingRules.place(false, true, card))
        assertEquals(AskPlace.OVER_APPS, IncomingRules.place(false, true, card.copy(ask = AskStyle.DIALOG)))
        assertEquals(AskPlace.NOTIFICATION, IncomingRules.place(false, canOverlay = false, card))
        assertEquals(AskPlace.NOTIFICATION, IncomingRules.place(false, true, card.copy(overApps = false)))
        assertEquals(AskPlace.NOTIFICATION, IncomingRules.place(false, true, card.copy(ask = AskStyle.DIALOG, overApps = false)))
    }

    @Test
    fun `several files get the side card and one file the mini card, in either place`() {
        assertEquals(AskLook.CARD, IncomingRules.look(card, 3))
        assertEquals(AskLook.MINI, IncomingRules.look(card, 1))
        // Choose on the card opens the dialog for several files; one file has nothing to choose.
        assertEquals(AskLook.DIALOG, IncomingRules.look(card, 3, choosing = true))
        assertEquals(AskLook.MINI, IncomingRules.look(card, 1, choosing = true))
        assertEquals("Accept 4 of 9", IncomingRules.acceptLabel(4, 9, "Accept all"))
        assertEquals("Accept all", IncomingRules.acceptLabel(9, 9, "Accept all"))
        assertEquals("Accept", IncomingRules.acceptLabel(0, 9, "Accept"))
        assertEquals("2 of 3 ticked", IncomingRules.chosenLine(2, 3))
        assertEquals(null, IncomingRules.chosenLine(3, 3))
        assertEquals(AskLook.MINI, IncomingRules.look(card.copy(overApps = false), 1))
    }

    @Test
    fun `the full dialog is the full dialog for one file as for several`() {
        assertEquals(AskLook.DIALOG, IncomingRules.look(card.copy(ask = AskStyle.DIALOG), 3))
        assertEquals(AskLook.DIALOG, IncomingRules.look(card.copy(ask = AskStyle.DIALOG), 1))
        // The switch is about where it asks, never how it looks.
        assertEquals(AskLook.DIALOG, IncomingRules.look(card.copy(ask = AskStyle.DIALOG, overApps = false), 3))
    }

    @Test
    fun `the summary names the first file, the rest by kind, and the size`() {
        assertEquals("IMG_1.jpg · 10 B", IncomingRules.summary(listOf(f("IMG_1.jpg")), ::size))
        assertEquals(
            "IMG_1.jpg, a video and notes.md · 30 B",
            IncomingRules.summary(listOf(f("IMG_1.jpg"), f("VID.mp4"), f("notes.md")), ::size),
        )
        assertEquals("a.jpg and 4 more · 50 B", IncomingRules.summary((1..5).map { f("a.jpg") }, ::size))
    }

    @Test
    fun `a folder arrives as its zip and adds no size it does not know`() {
        assertEquals("Trip.zip", IncomingRules.summary(listOf(f("Trip", size = 0, dir = true)), ::size))
        assertEquals("a.jpg and a folder · 10 B", IncomingRules.summary(listOf(f("a.jpg"), f("Trip", 999, dir = true)), ::size))
    }

    @Test
    fun `three tiles at most, the third standing for the rest`() {
        assertEquals(1, IncomingRules.tiles(1))
        assertEquals(3, IncomingRules.tiles(7))
        assertEquals(0, IncomingRules.moreOnLast(3))
        assertEquals(5, IncomingRules.moreOnLast(7))
    }

    @Test
    fun `whatever the sender can draw is asked for a thumbnail, nothing else`() {
        assertTrue(IncomingRules.hasThumb("IMG.JPG"))
        assertTrue(IncomingRules.hasThumb("clip.mp4"))
        assertTrue(IncomingRules.hasThumb("song.mp3"))
        assertTrue(IncomingRules.hasThumb("app.apk"))
        assertFalse(IncomingRules.hasThumb("notes.md"))
    }

    private val room = IncomingRules.Area(0, 0, 1080, 2400)

    @Test
    fun `a floating viewer opens under its card, lined up with the card's edge`() {
        val card = IncomingRules.Area(300, 100, 1056, 600)
        assertEquals(Pair(1056 - 720, 624), IncomingRules.floatAt(room, card, 720, 450, 24))
    }

    @Test
    fun `with no room below it opens above, and with neither it opens beside`() {
        val low = IncomingRules.Area(300, 1900, 1056, 2350)
        assertEquals(Pair(336, 1900 - 24 - 450), IncomingRules.floatAt(room, low, 720, 450, 24))
        val wide = IncomingRules.Area(0, 0, 2400, 1080)
        val tall = IncomingRules.Area(1600, 80, 2376, 1000)
        assertEquals(Pair(1600 - 24 - 720, 80), IncomingRules.floatAt(wide, tall, 720, 450, 24))
    }

    @Test
    fun `a card on the left lines the viewer up with its left edge, and no card means the middle`() {
        assertEquals(24, IncomingRules.floatAt(room, IncomingRules.Area(24, 100, 780, 600), 720, 450, 24).first)
        assertEquals(Pair(180, 975), IncomingRules.floatAt(room, null, 720, 450, 24))
    }

    @Test
    fun `the badge is the first letter or digit`() {
        assertEquals("N", IncomingRules.initial("nova 10"))
        assertEquals("7", IncomingRules.initial(" 7d"))
        assertEquals("?", IncomingRules.initial("--"))
    }

    @Test
    fun `stored values read back, and anything unknown is the default`() {
        // The retired Notification look reads as the card; the store turns its switch off.
        assertEquals(AskStyle.CARD, AskStyle.of("notice"))
        assertEquals(AskStyle.CARD, AskStyle.of(null))
        assertEquals(AskStyle.DIALOG, AskStyle.of("dialog"))
        assertEquals(AskStyle.CARD, AskStyle.of("sheet"))
    }

    @Test
    fun `the Share page row says whether it is ready and how it asks`() {
        assertEquals("Only while Filet is open · asks with a side card", IncomingWords.row(card, overlay = true))
        assertEquals("Ready while closed · asks with a notification", IncomingWords.row(card.copy(ready = true), overlay = false))
        assertEquals("Only while Filet is open · asks with the full dialog", IncomingWords.row(card.copy(ask = AskStyle.DIALOG), overlay = true))
        assertEquals("Only while Filet is open · asks with a notification", IncomingWords.row(card.copy(overApps = false), overlay = true))
        assertEquals("Pop-ups off · sends wait here", IncomingWords.row(card, overlay = true, popups = Popups.OFF_HOUR))
        assertEquals("Pop-ups off · sends wait here", IncomingWords.row(card, overlay = true, popups = Popups.OFF))
    }
}
